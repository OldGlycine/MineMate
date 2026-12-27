package dev.minemate.mateforge.control;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class BotFrameCaptureTest {
    @BeforeEach
    void reset() {
        FrameCapture.resetForTest();
        BotFrameCapture.resetForTest();
    }

    @Test
    void publishExternalAndCacheHit() {
        byte[] jpg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9};
        var f = new BotFrameCapture.CapturedFrame(
            BotFrameCapture.currentEpoch(),
            BotFrameCapture.nextCaptureId(),
            System.nanoTime(),
            320, 180, 512, 72, "bot_voxel", jpg
        );
        BotFrameCapture.publishExternal(f);
        var cached = BotFrameCapture.tryCached(512, 0.72f, false, 0L);
        assertNotNull(cached);
        assertEquals("bot_voxel", cached.povSource());
        assertArrayEquals(jpg, cached.jpegBytes());
        // World reset invalidates bot frame cache immediately
        BotFrameCapture.onWorldReset();
        assertNull(BotFrameCapture.tryCached(512, 0.72f, false, 0L));
    }

    @Test
    void glCaptureQueueAndWorldResetCancelsPending() throws Exception {
        FrameCapture.clientAlive();
        UUID botId = UUID.randomUUID();
        CompletableFuture<BotFrameCapture.CapturedFrame> waiter = CompletableFuture.supplyAsync(
            () -> BotFrameCapture.captureGlFrame(botId, "MateBot", 512, 0.72f, true, 0L, 1500)
        );
        BotFrameCapture.Request req = null;
        for (int i = 0; i < 50 && req == null; i++) {
            req = BotFrameCapture.poll();
            if (req == null) Thread.sleep(10);
        }
        assertNotNull(req);
        assertEquals(botId, req.botUuid());
        assertEquals("MateBot", req.botName());
        byte[] jpg = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, (byte) 0xFF, (byte) 0xD9};
        BotFrameCapture.complete(req, new BotFrameCapture.CapturedFrame(
            req.epoch(), BotFrameCapture.nextCaptureId(), System.nanoTime(), 512, 288, 512, 72, "bot_gl", jpg
        ));
        var delivered = waiter.get();
        assertEquals("bot_gl", delivered.povSource());
        assertArrayEquals(jpg, delivered.jpegBytes());
    }
    @Test void timeoutDoesNotPoisonQueue() {
        FrameCapture.clientAlive();
        UUID id = UUID.randomUUID();
        for (int i=0; i<4; i++) {
            var ex = assertThrows(IllegalStateException.class, () ->
                BotFrameCapture.captureGlFrame(id,"MateBot",512,0.72f,true,0,150));
            assertEquals("bot_gl_timeout",ex.getMessage());
            assertNull(BotFrameCapture.poll());
        }
    }

    @Test void lateCompletionCannotPublishAfterTimeoutOrReset() {
        var future = new CompletableFuture<BotFrameCapture.CapturedFrame>();
        var req = new BotFrameCapture.Request(BotFrameCapture.currentEpoch(),UUID.randomUUID(),
            "MateBot",512,0.72f,72,System.nanoTime(),future);
        future.completeExceptionally(new IllegalStateException("timeout"));
        var frame = new BotFrameCapture.CapturedFrame(req.epoch(),BotFrameCapture.nextCaptureId(),
            System.nanoTime(),160,90,512,72,"bot_gl",new byte[]{1});
        BotFrameCapture.complete(req,frame);
        assertNull(BotFrameCapture.tryCached(512,0.72f,false,0));
        BotFrameCapture.onWorldReset();
        BotFrameCapture.publishExternal(frame);
        assertNull(BotFrameCapture.tryCached(512,0.72f,false,0));
    }

    @Test void freshRequestsAreRateLimitedAndWorldResetClearsCooldown() throws Exception {
        FrameCapture.clientAlive();
        UUID id = UUID.randomUUID();
        long now = System.nanoTime();
        var first = CompletableFuture.supplyAsync(() ->
            BotFrameCapture.captureGlFrame(id, "MateBot", 512, 0.72f, true, 0, 2000));
        BotFrameCapture.Request a = awaitPoll(now);
        BotFrameCapture.fail(a, new IllegalStateException("bot_gl_shader_active"));
        assertThrows(Exception.class, first::get);
        assertFalse(BotFrameCapture.isGlDisabled());
        var second = CompletableFuture.supplyAsync(() ->
            BotFrameCapture.captureGlFrame(id, "MateBot", 320, 0.8f, true, 0, 2000));
        assertNull(BotFrameCapture.poll(now + BotFrameCapture.CACHE_TTL_NS - 1));
        assertNotNull(awaitPoll(now + BotFrameCapture.CACHE_TTL_NS));
        BotFrameCapture.onWorldReset();
        assertThrows(Exception.class, second::get);
        var third = CompletableFuture.supplyAsync(() ->
            BotFrameCapture.captureGlFrame(id, "MateBot", 512, 0.72f, true, 0, 2000));
        assertNotNull(awaitPoll(now));
        BotFrameCapture.onWorldReset();
        assertThrows(Exception.class, third::get);
    }

    private static BotFrameCapture.Request awaitPoll(long now) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            var req = BotFrameCapture.poll(now);
            if (req != null) return req;
            Thread.sleep(5);
        }
        fail("request was not queued");
        return null;
    }

    @Test void disabledGlFailsImmediatelyAndResetAllowsRetry() {
        FrameCapture.clientAlive();
        BotFrameCapture.disableGl();
        var ex = assertThrows(IllegalStateException.class, () -> BotFrameCapture.captureGlFrame(
            UUID.randomUUID(), "MateBot", 512, 0.72f, true, 0, 150));
        assertEquals("bot_gl_unavailable", ex.getMessage());
        assertNull(BotFrameCapture.poll());
        BotFrameCapture.onWorldReset();
        assertFalse(BotFrameCapture.isGlDisabled());
    }

}
