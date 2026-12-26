package dev.minemate.mateforge.control;

import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ControlTargetTest {
    private final UUID player=UUID.randomUUID();
    @AfterEach void cleanup() {
        if (ControlFrame.current()!=null) ControlFrame.current().revoke();
        ControlFrame.heartbeat(null);
    }
    @Test void lifecycleIsNotPartOfSkillBoundary() {
        assertEquals(Set.of(BotTarget.class,TakeoverTarget.class),Set.of(ControlTarget.class.getPermittedSubclasses()));
        for (var method:ControlTarget.class.getMethods())
            assertFalse(Set.of("doTick","onDisconnect","permissionsValid","login","close").contains(method.getName()));
        assertFalse(AutoCloseable.class.isAssignableFrom(TakeoverTarget.class));
    }
    @Test void manualOverrideInvalidatesAllFramesOfSession() {
        var lease=ControlFrame.begin(player);
        assertTrue(lease.publish(1,0,true,false,45,10,false));
        var first=ControlFrame.current();
        assertTrue(first.live());
        assertTrue(lease.publish(0,1,false,false,90,10,true));
        assertFalse(first.live());
        first.revoke();
        assertNull(ControlFrame.current());
        assertFalse(lease.valid());
        assertFalse(lease.publish(1,0,true,false,90,0,true));
    }
    @Test void stopInvalidatesGenerationAndCannotResumeAfterReauthorization() {
        var lease=ControlFrame.begin(player);
        var stopped=lease.halt();
        assertFalse(lease.valid());
        assertTrue(stopped.valid());
        assertFalse(stopped.live());
        assertTrue(stopped.generation()>lease.generation());
        assertFalse(lease.publish(1,0,true,false,0,0,true));
        var fresh=ControlFrame.begin(player);
        stopped.revoke();
        assertTrue(fresh.valid());
        assertNotEquals(stopped.sessionId(),fresh.sessionId());
        assertFalse(stopped.publish(1,0,true,false,0,0,false));
    }
    @Test void expiresAtDeadlineAndStaleStopCannotAcquireNewLease() {
        var lease=ControlFrame.begin(player);
        assertTrue(lease.publish(1,0,false,false,0,0,false));
        var frame=ControlFrame.current();
        assertTrue(frame.liveAt(frame.expiresAt()-1));
        assertFalse(frame.liveAt(frame.expiresAt()));
        var fresh=ControlFrame.begin(UUID.randomUUID());
        assertNull(lease.halt());
        assertTrue(fresh.valid());
    }
    @Test void concurrentRevokeWinsAgainstDelayedPublisher() throws Exception {
        var lease=ControlFrame.begin(player);
        var closed=new java.util.concurrent.CountDownLatch(1);
        var publish=java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { closed.await(); } catch (InterruptedException ex) { throw new AssertionError(ex); }
            return lease.publish(1,0,true,false,0,0,false);
        });
        lease.revoke();
        closed.countDown();
        assertFalse(publish.get(2,java.util.concurrent.TimeUnit.SECONDS));
        assertNull(ControlFrame.current());
    }
    @Test void localBridgeOnlyServesSameUuid() {
        ControlFrame.resetForTest();
        assertFalse(ControlFrame.connected(player));
        ControlFrame.heartbeat(player);
        assertTrue(ControlFrame.connected(player));
        assertFalse(ControlFrame.isPaused(player));
        // Tolerates brief client render/GC hitches (e.g. 2.5s) without dropping movement bridge
        long now = System.nanoTime();
        assertTrue(ControlFrame.connectedAt(player, now + 2_500_000_000L));
        assertFalse(ControlFrame.connectedAt(player, now + ControlFrame.HEARTBEAT_TIMEOUT_NS + 1_000_000L));
        assertFalse(ControlFrame.connected(UUID.randomUUID()));
        // Paused heartbeat keeps connection alive while explicitly flagging paused state and incrementing suspensionSeq!
        long suspBefore = ControlFrame.suspensionSeq();
        ControlFrame.heartbeat(player, true, true, true, false);
        assertTrue(ControlFrame.connected(player));
        assertTrue(ControlFrame.isPaused(player));
        assertTrue(ControlFrame.isScreenOpen(player));
        assertTrue(ControlFrame.suspensionSeq() > suspBefore);
        assertFalse(ControlFrame.isPaused(UUID.randomUUID()));
        assertFalse(ControlFrame.isScreenOpen(UUID.randomUUID()));
        // Dead player heartbeat immediately disconnects AND clears paused/screenOpen state
        ControlFrame.heartbeat(player, false, true, true, true);
        assertFalse(ControlFrame.connected(player));
        assertFalse(ControlFrame.isPaused(player));
        assertFalse(ControlFrame.isScreenOpen(player));
        ControlFrame.heartbeat(null);
        assertFalse(ControlFrame.connected(player));
    }
    @Test void frameCaptureCachesCoalescesAndIsolatesMixedProfilesAndEpochs() throws Exception {
        FrameCapture.resetForTest();
        try {
            FrameCapture.clientAlive();
            byte[] jpeg1280 = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3, (byte) 0xFF, (byte) 0xD9};
            byte[] jpeg640 = new byte[]{(byte) 0xFF, (byte) 0xD8, 9, 8, (byte) 0xFF, (byte) 0xD9};
            var exec = java.util.concurrent.Executors.newFixedThreadPool(4);
            try {
                // 1) Compatible concurrent callers coalesce onto ONE render request
                var c1 = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(1280, 0.75f, false, 0L, 1500), exec);
                FrameCapture.Request req1 = null;
                for (int i = 0; i < 100 && req1 == null; i++) {
                    req1 = FrameCapture.poll();
                    if (req1 == null) Thread.sleep(5);
                }
                assertNotNull(req1);
                var c2 = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(1280, 0.75f, false, 0L, 1500), exec);
                Thread.sleep(25);
                assertNull(FrameCapture.poll()); // Coalesced, zero duplicate GPU captures!

                // 2) Incompatible resolution OR quality request queues separately — NEVER substitutes profiles!
                var cSmall = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(640, 0.40f, false, 0L, 1500), exec);
                FrameCapture.Request reqSmall = null;
                for (int i = 0; i < 100 && reqSmall == null; i++) {
                    reqSmall = FrameCapture.poll();
                    if (reqSmall == null) Thread.sleep(5);
                }
                assertNotNull(reqSmall);
                assertEquals(640, reqSmall.maxEdge());

                long id1 = FrameCapture.nextCaptureId();
                FrameCapture.complete(req1, new FrameCapture.CapturedFrame(
                    req1.epoch(), id1, System.nanoTime(), 1280, 720, 1280, 75, jpeg1280));
                long id2 = FrameCapture.nextCaptureId();
                FrameCapture.complete(reqSmall, new FrameCapture.CapturedFrame(
                    reqSmall.epoch(), id2, System.nanoTime(), 640, 360, 640, 40, jpeg640));

                assertArrayEquals(jpeg1280, c1.get(2, java.util.concurrent.TimeUnit.SECONDS).jpegBytes());
                assertArrayEquals(jpeg1280, c2.get(2, java.util.concurrent.TimeUnit.SECONDS).jpegBytes());
                assertArrayEquals(jpeg640, cSmall.get(2, java.util.concurrent.TimeUnit.SECONDS).jpegBytes());

                // 3) Exact profile cache hit works with zero poll; different quality (0.45f vs 0.40f), fresh=true, or minCaptureId bypasses cache!
                assertArrayEquals(jpeg640, FrameCapture.captureFrame(640, 0.40f, false, 0L, 500).jpegBytes());
                assertNull(FrameCapture.poll());
                assertNull(FrameCapture.tryCached(640, 0.45f, false, 0L));
                assertNull(FrameCapture.tryCached(640, 0.40f, true, 0L));
                assertNull(FrameCapture.tryCached(640, 0.40f, false, id2));

                // 3b) fresh=true MUST NEVER coalesce onto an already-polled request (pre-action pixels)!
                var preAction = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(800, 0.80f, false, 0L, 1500), exec);
                FrameCapture.Request polledReq = null;
                for (int i = 0; i < 100 && polledReq == null; i++) {
                    polledReq = FrameCapture.poll();
                    if (polledReq == null) Thread.sleep(5);
                }
                assertNotNull(polledReq);
                assertTrue(polledReq.polled().get());
                long beforeFreshNs = System.nanoTime();
                var freshAfter = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(800, 0.80f, true, id2, 1500), exec);
                FrameCapture.Request freshReq = null;
                for (int i = 0; i < 100 && freshReq == null; i++) {
                    freshReq = FrameCapture.poll();
                    if (freshReq == null) Thread.sleep(5);
                }
                assertNotNull(freshReq);
                assertNotSame(polledReq, freshReq);
                FrameCapture.complete(polledReq, new FrameCapture.CapturedFrame(
                    polledReq.epoch(), FrameCapture.nextCaptureId(), beforeFreshNs - 5_000_000L, 800, 450, 800, 80, jpeg640));
                long freshId = FrameCapture.nextCaptureId();
                FrameCapture.complete(freshReq, new FrameCapture.CapturedFrame(
                    freshReq.epoch(), freshId, System.nanoTime(), 800, 450, 800, 80, jpeg1280));
                assertArrayEquals(jpeg640, preAction.get(2, java.util.concurrent.TimeUnit.SECONDS).jpegBytes());
                var freshRes = freshAfter.get(2, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(freshId, freshRes.captureId());
                assertArrayEquals(jpeg1280, freshRes.jpegBytes());

                // 3c) Post-fetch validation rejects stale captureId or pre-call timestamp with frame_stale!
                var staleCheck = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try { FrameCapture.captureFrame(720, 0.80f, true, 999999L, 1500); return "ok"; }
                    catch (RuntimeException ex) { return ex.getMessage(); }
                }, exec);
                FrameCapture.Request staleIdReq = null;
                for (int i = 0; i < 100 && staleIdReq == null; i++) {
                    staleIdReq = FrameCapture.poll();
                    if (staleIdReq == null) Thread.sleep(5);
                }
                assertNotNull(staleIdReq);
                FrameCapture.complete(staleIdReq, new FrameCapture.CapturedFrame(
                    staleIdReq.epoch(), 100L, System.nanoTime(), 720, 405, 720, 80, jpeg640));
                assertEquals("frame_stale", staleCheck.get(2, java.util.concurrent.TimeUnit.SECONDS));

                // 3d) Deterministic inverse-order race: frame completes SUCCESSFULLY in epoch N, THEN onWorldReset() advances to N+1
                // BEFORE waiter consumes -> validateDelivered MUST throw frame_stale!
                long epBefore = FrameCapture.currentEpoch();
                long beforeCallNs = System.nanoTime();
                var invReq = new FrameCapture.Request(epBefore, 640, 0.80f, 80, beforeCallNs, new java.util.concurrent.CompletableFuture<>());
                FrameCapture.complete(invReq, new FrameCapture.CapturedFrame(
                    epBefore, FrameCapture.nextCaptureId(), System.nanoTime(), 640, 360, 640, 80, jpeg640));
                assertTrue(invReq.future().isDone() && !invReq.future().isCompletedExceptionally());
                FrameCapture.CapturedFrame completedOld = invReq.future().get(1, java.util.concurrent.TimeUnit.SECONDS);
                // Now world resets to epBefore+1 BEFORE waiter finishes delivery check:
                FrameCapture.onWorldReset();
                FrameCapture.clientAlive();
                assertTrue(FrameCapture.currentEpoch() > epBefore);
                var staleEx = assertThrows(IllegalStateException.class, () ->
                    FrameCapture.validateDelivered(completedOld, epBefore, 0L, true, beforeCallNs));
                assertEquals("frame_stale", staleEx.getMessage());

                // 3e) Fractional JPEG quality is normalized ONCE so encoder and cache agree 100% identically!
                var fracFut = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(640, 0.796f, true, 0L, 1500), exec);
                FrameCapture.Request fracReq = null;
                for (int i = 0; i < 100 && fracReq == null; i++) {
                    fracReq = FrameCapture.poll();
                    if (fracReq == null) Thread.sleep(5);
                }
                assertNotNull(fracReq);
                assertEquals(80, fracReq.qualityPct());
                assertEquals(0.80f, fracReq.quality(), 0.0001f);
                FrameCapture.complete(fracReq, new FrameCapture.CapturedFrame(
                    fracReq.epoch(), FrameCapture.nextCaptureId(), System.nanoTime(), 640, 360, 640, fracReq.qualityPct(), jpeg640));
                assertEquals(80, fracFut.get(2, java.util.concurrent.TimeUnit.SECONDS).qualityPct());

                // 4) Creator timeout does NOT cancel another coalesced waiter sharing the same future
                var shortWait = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try { FrameCapture.captureFrame(1024, 0.70f, true, 0L, 200); return "ok"; }
                    catch (RuntimeException ex) { return ex.getMessage(); }
                }, exec);
                FrameCapture.Request reqShared = null;
                for (int i = 0; i < 100 && reqShared == null; i++) {
                    reqShared = FrameCapture.poll();
                    if (reqShared == null) Thread.sleep(5);
                }
                assertNotNull(reqShared);
                var longWait = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> FrameCapture.captureFrame(1024, 0.70f, false, 0L, 1500), exec);
                assertEquals("frame_timeout", shortWait.get(2, java.util.concurrent.TimeUnit.SECONDS));
                FrameCapture.complete(reqShared, new FrameCapture.CapturedFrame(
                    reqShared.epoch(), FrameCapture.nextCaptureId(), System.nanoTime(), 1024, 576, 1024, 70, jpeg1280));
                assertArrayEquals(jpeg1280, longWait.get(2, java.util.concurrent.TimeUnit.SECONDS).jpegBytes());

                // 5) Encoder backpressure flag prevents concurrent raw allocations
                assertTrue(FrameCapture.tryBeginEncode());
                assertFalse(FrameCapture.tryBeginEncode());
                FrameCapture.endEncode();
                assertTrue(FrameCapture.tryBeginEncode());
                FrameCapture.endEncode();

                // 6) World reset increments epoch, makes capture unavailable, and rejects late stale-epoch publishes!
                long oldEpoch = FrameCapture.currentEpoch();
                var staleReq = new FrameCapture.Request(oldEpoch, 1280, 0.75f, 75, System.nanoTime(), new java.util.concurrent.CompletableFuture<>());
                FrameCapture.onWorldReset();
                assertFalse(FrameCapture.available());
                assertTrue(FrameCapture.currentEpoch() > oldEpoch);
                FrameCapture.complete(staleReq, new FrameCapture.CapturedFrame(
                    oldEpoch, FrameCapture.nextCaptureId(), System.nanoTime(), 1280, 720, 1280, 75, jpeg1280));
                assertTrue(staleReq.future().isCompletedExceptionally());
                FrameCapture.clientAlive();
                assertNull(FrameCapture.tryCached(1280, 0.75f, false, 0L));
            } finally {
                exec.shutdownNow();
            }
        } finally {
            FrameCapture.resetForTest();
        }
    }
    @Test void chatAndGuiKeysNeverRevokeTakeoverWhileGameplayMovementAndActiveEscAlwaysDo() {
        // Typing WASD/Space/Esc while ChatScreen or any GUI is open must NOT revoke 1P takeover
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(true, false, true, false, true));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(true, true, true, false, true));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(true, true, true, true, false));
        // Pressing Esc while idle (no live movement AND no active task) unlocks cursor for Console without revoking
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(false, false, false, true, false));
        // Pressing Esc while AI is actively moving OR has an active takeover task (even between 175ms ticks/recovery) revokes immediately!
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(false, true, false, true, false));
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(false, false, true, true, false));
        // Pressing manual WASD/Space/Shift during gameplay (no screen open) always revokes immediately
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(false, false, false, false, true));
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldRevokeKey(false, true, true, false, true));
        // Focus-loss pause policy matches BOTH values of pauseOnLostFocus deterministically
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.isFocusPaused(false, true));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.isFocusPaused(false, false));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.isFocusPaused(true, true));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.isFocusPaused(true, false));
    }
    @Test void revokeRecordsExactReasonAndUnderwaterAutoFloatProtectsTakeoverPlayer() {
        ControlFrame.resetForTest();
        var lease = ControlFrame.begin(player);
        assertEquals("", ControlFrame.lastRevokeReason());
        lease.revoke("player_died");
        assertEquals("player_died", ControlFrame.lastRevokeReason());
        assertNull(ControlFrame.current());

        var lease2 = ControlFrame.begin(player);
        assertEquals("", ControlFrame.lastRevokeReason());
        lease2.revoke("manual_input");
        assertEquals("manual_input", ControlFrame.lastRevokeReason());

        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldAutoFloat(true, true, 300, 300));
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldAutoFloat(true, false, 300, 300));
        assertTrue(dev.minemate.mateforge.client.TakeoverClientBridge.shouldAutoFloat(false, true, 240, 300));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.shouldAutoFloat(false, true, 300, 300));
        assertFalse(dev.minemate.mateforge.client.TakeoverClientBridge.shouldAutoFloat(false, false, 300, 300));
    }
}
