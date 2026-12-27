package dev.minemate.mateforge.control;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Pure-JDK bounded frame producer & cache for MateBot's independent first-person camera POV.
 * Bridges loopback HTTP GET /frame?pov=bot (and /stream?pov=bot) to the Dist.CLIENT OpenGL
 * camera provider without colliding with 1P host captures in {@link FrameCapture}.
 * The client uses an offscreen depth target; unavailable/unsafe GL falls back to the voxel camera.
 */
public final class BotFrameCapture {
    public record CapturedFrame(
        long epoch,
        long captureId,
        long capturedAtNs,
        int width,
        int height,
        int maxEdge,
        int qualityPct,
        String povSource,
        byte[] jpegBytes
    ) {
        public long ageMs() {
            return Math.max(0L, (System.nanoTime() - capturedAtNs) / 1_000_000L);
        }
    }

    public record Request(
        long epoch,
        UUID botUuid,
        String botName,
        int maxEdge,
        float quality,
        int qualityPct,
        long requestedAtNs,
        AtomicBoolean polled,
        CompletableFuture<CapturedFrame> future
    ) {
        public Request(long epoch, UUID botUuid, String botName, int maxEdge, float quality, int qualityPct, long requestedAtNs, CompletableFuture<CapturedFrame> future) {
            this(epoch, botUuid, botName, maxEdge, quality, qualityPct, requestedAtNs, new AtomicBoolean(false), future);
        }
    }

    public static final long CACHE_TTL_NS = 450_000_000L;
    private static final int MAX_PENDING_QUEUE = 2;

    private static final Object LOCK = new Object();
    private static final AtomicLong EPOCH = new AtomicLong(1);
    private static final AtomicLong CAPTURE_SEQ = new AtomicLong(0);
    private static final AtomicBoolean ENCODING = new AtomicBoolean(false);
    private static final Deque<Request> PENDING = new ArrayDeque<>(MAX_PENDING_QUEUE);
    private static final List<Request> IN_FLIGHT = new ArrayList<>(4);
    private static volatile CapturedFrame latest;
    private static volatile boolean glDisabled = false;
    private static volatile long lastGlRenderUs = 0;
    private static long nextGlRenderNs;

    private BotFrameCapture() {}

    public static long currentEpoch() { return EPOCH.get(); }
    public static long nextCaptureId() { return CAPTURE_SEQ.incrementAndGet(); }
    public static boolean tryBeginEncode() { return ENCODING.compareAndSet(false, true); }
    public static void endEncode() { ENCODING.set(false); }
    public static boolean isEncoding() { return ENCODING.get(); }
    public static boolean isGlDisabled() { return glDisabled; }
    public static void disableGl() { glDisabled = true; }
    public static void recordGlRenderNs(long ns) { lastGlRenderUs = Math.max(0L, ns / 1000L); }
    public static long lastGlRenderUs() { return lastGlRenderUs; }

    public static void onWorldReset() {
        List<Request> cancelled = new ArrayList<>();
        synchronized (LOCK) {
            EPOCH.incrementAndGet();
            latest = null;
            nextGlRenderNs = 0;
            glDisabled = false;
            cancelled.addAll(PENDING);
            PENDING.clear();
            cancelled.addAll(IN_FLIGHT);
            IN_FLIGHT.clear();
        }
        var ex = new IllegalStateException("world_reset");
        for (Request r : cancelled) {
            r.future().completeExceptionally(ex);
        }
    }

    static void resetForTest() {
        onWorldReset();
        ENCODING.set(false);
        lastGlRenderUs = 0;
    }

    public static Request poll() {
        return poll(System.nanoTime());
    }

    // Limit actual passes, including fresh requests and requests with different sizes/quality.
    static Request poll(long nowNs) {
        synchronized (LOCK) {
            if (nextGlRenderNs != 0 && nowNs - nextGlRenderNs < 0) return null;
            long ep = EPOCH.get();
            while (!PENDING.isEmpty()) {
                Request r = PENDING.pollFirst();
                if (r.epoch() != ep || r.future().isDone()) continue;
                r.polled().set(true);
                nextGlRenderNs = nowNs + CACHE_TTL_NS;
                return r;
            }
            return null;
        }
    }

    public static void complete(Request req, CapturedFrame frame) {
        boolean accepted;
        synchronized (LOCK) {
            IN_FLIGHT.remove(req);
            accepted = (!req.future().isDone() && frame != null && frame.epoch() == EPOCH.get() && req.epoch() == EPOCH.get());
            if (accepted) {
                latest = frame;
            }
        }
        if (accepted) {
            req.future().complete(frame);
        } else {
            req.future().completeExceptionally(new IllegalStateException("world_reset"));
        }
    }

    public static void fail(Request req, Throwable err) {
        synchronized (LOCK) {
            IN_FLIGHT.remove(req);
        }
        req.future().completeExceptionally(err);
    }

    public static void publishExternal(CapturedFrame frame) {
        synchronized (LOCK) {
            if (frame != null && frame.epoch() == EPOCH.get()) {
                latest = frame;
            }
        }
    }

    public static CapturedFrame tryCached(int maxEdge, float quality, boolean fresh, long minCaptureId) {
        if (fresh) return null;
        int edge = Math.max(160, Math.min(1280, maxEdge));
        int qPct = Math.max(25, Math.min(95, Math.round(quality * 100.0f)));
        long now = System.nanoTime();
        long ep = EPOCH.get();
        CapturedFrame c = latest;
        if (c != null
            && c.epoch() == ep
            && c.captureId() > minCaptureId
            && now - c.capturedAtNs() < CACHE_TTL_NS
            && c.maxEdge() == edge
            && c.qualityPct() == qPct) {
            return c;
        }
        return null;
    }

    public static CapturedFrame latestRecent(long minCaptureId, long maxAgeNs) {
        long now = System.nanoTime();
        long ep = EPOCH.get();
        CapturedFrame c = latest;
        if (c != null && c.epoch() == ep && c.captureId() > minCaptureId && (now - c.capturedAtNs()) <= maxAgeNs) {
            return c;
        }
        return null;
    }

    public static CapturedFrame captureGlFrame(UUID botUuid, String botName, int maxEdge, float quality, boolean fresh, long minCaptureId, long timeoutMs) {
        if (glDisabled || !FrameCapture.available()) {
            throw new IllegalStateException("bot_gl_unavailable");
        }
        int edge = Math.max(160, Math.min(1280, maxEdge));
        int qPct = Math.max(25, Math.min(95, Math.round(quality * 100.0f)));
        float q = qPct / 100.0f;
        long callStartNs = System.nanoTime();

        CompletableFuture<CapturedFrame> fut = null;
        long reqEpoch;
        synchronized (LOCK) {
            long ep = EPOCH.get();
            reqEpoch = ep;
            CapturedFrame c = latest;
            if (!fresh
                && c != null
                && c.epoch() == ep
                && "bot_gl".equals(c.povSource())
                && c.captureId() > minCaptureId
                && callStartNs - c.capturedAtNs() < CACHE_TTL_NS
                && c.maxEdge() == edge
                && c.qualityPct() == qPct) {
                return c;
            }
            for (Request active : IN_FLIGHT) {
                if (active.epoch() == ep
                    && !active.future().isDone()
                    && active.botUuid().equals(botUuid)
                    && active.maxEdge() == edge
                    && active.qualityPct() == qPct
                    && (!fresh || !active.polled().get())) {
                    fut = active.future();
                    break;
                }
            }
            if (fut == null) {
                if (PENDING.size() >= MAX_PENDING_QUEUE) {
                    throw new IllegalStateException("bot_frame_busy");
                }
                CompletableFuture<CapturedFrame> rawFut = new CompletableFuture<>();
                Request created = new Request(ep, botUuid, botName, edge, q, qPct, callStartNs, rawFut);
                PENDING.addLast(created);
                IN_FLIGHT.add(created);
                fut = rawFut;
            }
        }

        CapturedFrame res;
        try {
            res = fut.get(Math.max(150, Math.min(2500, timeoutMs)), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            synchronized (LOCK) {
                fut.completeExceptionally(new IllegalStateException("bot_gl_timeout"));
                PENDING.removeIf(r -> r.future().isDone());
                IN_FLIGHT.removeIf(r -> r.future().isDone());
            }
            throw new IllegalStateException("bot_gl_timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("bot_gl_interrupted", e);
        } catch (Exception e) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            throw new IllegalStateException(cause.getMessage() == null ? "bot_gl_failed" : cause.getMessage(), cause);
        }
        if (res == null || res.captureId() <= minCaptureId || res.epoch() != reqEpoch || res.epoch() != EPOCH.get()) {
            throw new IllegalStateException("bot_frame_stale");
        }
        return res;
    }
}
