package dev.minemate.mateforge.control;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Pure-JDK bounded frame producer & cache bridging loopback HTTP GET /frame to the optional
 * Dist.CLIENT OpenGL render thread.
 *
 * Guarantees:
 * - World-epoch isolation: late encodes from a logged-out world can NEVER publish to the next world.
 * - True acquisition-time freshness (`capturedAtNs` + monotonic `captureId`), never encode-completion time.
 * - Strict profile preservation: mixed resolution/quality callers NEVER receive mismatched bytes.
 * - Bounded backpressure (`tryBeginEncode()`): Render Thread never allocates raw buffers while encoder is busy.
 * - Caller timeout isolation: one caller timing out never cancels another waiter sharing the same future.
 */
public final class FrameCapture {
    public record CapturedFrame(
        long epoch,
        long captureId,
        long capturedAtNs,
        int width,
        int height,
        int maxEdge,
        int qualityPct,
        byte[] jpegBytes
    ) {
        public long ageMs() {
            return Math.max(0L, (System.nanoTime() - capturedAtNs) / 1_000_000L);
        }
    }

    public record Request(
        long epoch,
        int maxEdge,
        float quality,
        int qualityPct,
        long requestedAtNs,
        AtomicBoolean polled,
        CompletableFuture<CapturedFrame> future
    ) {
        public Request(long epoch, int maxEdge, float quality, int qualityPct, long requestedAtNs, CompletableFuture<CapturedFrame> future) {
            this(epoch, maxEdge, quality, qualityPct, requestedAtNs, new AtomicBoolean(false), future);
        }
    }

    public static final long CACHE_TTL_NS = 300_000_000L;
    private static final int MAX_PENDING_QUEUE = 2;

    private static final Object LOCK = new Object();
    private static final AtomicLong EPOCH = new AtomicLong(1);
    private static final AtomicLong CAPTURE_SEQ = new AtomicLong(0);
    private static final AtomicBoolean ENCODING = new AtomicBoolean(false);
    private static final Deque<Request> PENDING = new ArrayDeque<>(MAX_PENDING_QUEUE);
    private static final List<Request> IN_FLIGHT = new ArrayList<>(4);
    private static volatile CapturedFrame latest;
    private static volatile long lastClientBeat;

    // Telemetry counters for live profiling
    private static final AtomicLong STAT_CAPTURES = new AtomicLong();
    private static final AtomicLong STAT_CACHE_HITS = new AtomicLong();
    private static final AtomicLong STAT_COALESCED = new AtomicLong();
    private static final AtomicLong STAT_DROPPED_BUSY = new AtomicLong();
    private static final long[] RENDER_US_RING = new long[64];
    private static int renderRingPos = 0;
    private static int renderRingCount = 0;
    private static volatile long lastRenderUs = 0;
    private static volatile boolean gpuBlitActive = false;

    private FrameCapture() {}

    public static void clientAlive() { lastClientBeat = System.nanoTime(); }

    public static boolean available() {
        return lastClientBeat != 0 && System.nanoTime() - lastClientBeat < 5_000_000_000L;
    }

    public static long currentEpoch() { return EPOCH.get(); }

    public static long nextCaptureId() { return CAPTURE_SEQ.incrementAndGet(); }

    public static boolean tryBeginEncode() { return ENCODING.compareAndSet(false, true); }

    public static void endEncode() { ENCODING.set(false); }

    public static boolean isEncoding() { return ENCODING.get(); }

    public static void setGpuBlitActive(boolean active) { gpuBlitActive = active; }

    public static void recordRenderCaptureNs(long durationNs) {
        long us = Math.max(0L, durationNs / 1000L);
        lastRenderUs = us;
        synchronized (RENDER_US_RING) {
            RENDER_US_RING[renderRingPos] = us;
            renderRingPos = (renderRingPos + 1) % RENDER_US_RING.length;
            if (renderRingCount < RENDER_US_RING.length) renderRingCount++;
        }
    }

    public static Map<String, Object> stats() {
        long p50 = 0, p95 = 0, maxUs = 0;
        synchronized (RENDER_US_RING) {
            if (renderRingCount > 0) {
                long[] copy = Arrays.copyOf(RENDER_US_RING, renderRingCount);
                Arrays.sort(copy);
                p50 = copy[copy.length / 2];
                p95 = copy[Math.min(copy.length - 1, (int) Math.floor(copy.length * 0.95))];
                maxUs = copy[copy.length - 1];
            }
        }
        var m = new LinkedHashMap<String, Object>();
        m.put("epoch", EPOCH.get());
        m.put("captures", STAT_CAPTURES.get());
        m.put("cacheHits", STAT_CACHE_HITS.get());
        m.put("coalesced", STAT_COALESCED.get());
        m.put("droppedBusy", STAT_DROPPED_BUSY.get());
        m.put("encodingInFlight", ENCODING.get());
        m.put("gpuBlitActive", gpuBlitActive);
        m.put("lastRenderUs", lastRenderUs);
        m.put("p50RenderUs", p50);
        m.put("p95RenderUs", p95);
        m.put("maxRenderUs", maxUs);
        return m;
    }

    public static void onWorldReset() {
        List<Request> cancelled = new ArrayList<>();
        synchronized (LOCK) {
            EPOCH.incrementAndGet();
            lastClientBeat = 0;
            latest = null;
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
        STAT_CAPTURES.set(0);
        STAT_CACHE_HITS.set(0);
        STAT_COALESCED.set(0);
        STAT_DROPPED_BUSY.set(0);
        synchronized (RENDER_US_RING) {
            renderRingPos = 0;
            renderRingCount = 0;
        }
        lastRenderUs = 0;
        gpuBlitActive = false;
    }

    /** Poll next pending capture request ONLY if encoder has capacity (prevents raw pixel pileup). */
    public static Request poll() {
        synchronized (LOCK) {
            long ep = EPOCH.get();
            while (!PENDING.isEmpty()) {
                Request r = PENDING.pollFirst();
                if (r.epoch() != ep || r.future().isDone()) continue;
                r.polled().set(true);
                return r;
            }
            return null;
        }
    }

    /** Called by encoder worker upon successful JPEG encode; drops stale world epochs safely. */
    public static void complete(Request req, CapturedFrame frame) {
        boolean accepted;
        synchronized (LOCK) {
            IN_FLIGHT.remove(req);
            accepted = (frame != null && frame.epoch() == EPOCH.get() && req.epoch() == EPOCH.get());
            if (accepted) {
                latest = frame;
                STAT_CAPTURES.incrementAndGet();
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

    private static boolean profileCompatible(int haveEdge, int haveQualityPct, int wantEdge, int wantQualityPct) {
        // Exact resolution and quality profile contract: never substitute lower quality or different maxEdge.
        return haveEdge == wantEdge && haveQualityPct == wantQualityPct;
    }

    /** Fast non-blocking cache peek (0ms, zero semaphore/GPU work). */
    public static CapturedFrame tryCached(int maxEdge, float quality, boolean fresh, long minCaptureId) {
        if (fresh || !available()) return null;
        int edge = Math.max(160, Math.min(1920, maxEdge));
        int qPct = Math.max(25, Math.min(95, Math.round(quality * 100.0f)));
        long now = System.nanoTime();
        long ep = EPOCH.get();
        CapturedFrame c = latest;
        if (c != null
            && c.epoch() == ep
            && c.captureId() > minCaptureId
            && now - c.capturedAtNs() < CACHE_TTL_NS
            && profileCompatible(c.maxEdge(), c.qualityPct(), edge, qPct)) {
            STAT_CACHE_HITS.incrementAndGet();
            return c;
        }
        return null;
    }

    public static CapturedFrame captureFrame(int maxEdge, float quality, boolean fresh, long minCaptureId, long timeoutMs) {
        if (!available()) throw new IllegalStateException("client_frame_unavailable");
        int edge = Math.max(160, Math.min(1920, maxEdge));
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
                && c.captureId() > minCaptureId
                && callStartNs - c.capturedAtNs() < CACHE_TTL_NS
                && profileCompatible(c.maxEdge(), c.qualityPct(), edge, qPct)) {
                STAT_CACHE_HITS.incrementAndGet();
                return c;
            }
            for (Request active : IN_FLIGHT) {
                if (active.epoch() == ep
                    && !active.future().isDone()
                    && profileCompatible(active.maxEdge(), active.qualityPct(), edge, qPct)
                    // A fresh request may ONLY coalesce onto an UNPOLLED request whose pixels have NOT been captured yet!
                    && (!fresh || !active.polled().get())) {
                    STAT_COALESCED.incrementAndGet();
                    fut = active.future();
                    break;
                }
            }
            if (fut == null) {
                if (PENDING.size() >= MAX_PENDING_QUEUE) {
                    STAT_DROPPED_BUSY.incrementAndGet();
                    throw new IllegalStateException("frame_busy");
                }
                CompletableFuture<CapturedFrame> rawFut = new CompletableFuture<>();
                Request created = new Request(ep, edge, q, qPct, callStartNs, rawFut);
                PENDING.addLast(created);
                IN_FLIGHT.add(created);
                fut = rawFut;
            }
        }

        CapturedFrame res;
        try {
            res = fut.get(Math.max(200, Math.min(5000, timeoutMs)), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Never cancel the shared future — other coalesced waiters may still be awaiting it!
            throw new IllegalStateException("frame_timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("frame_interrupted", e);
        } catch (Exception e) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            throw new IllegalStateException("frame_failed: " + cause.getMessage(), cause);
        }
        return validateDelivered(res, reqEpoch, minCaptureId, fresh, callStartNs);
    }

    /** Enforces exact CURRENT epoch, availability, monotonic captureId, and acquisition freshness upon waiter consumption. */
    static CapturedFrame validateDelivered(CapturedFrame res, long reqEpoch, long minCaptureId, boolean fresh, long callStartNs) {
        if (res == null
            || res.epoch() != reqEpoch
            || res.epoch() != EPOCH.get()
            || !available()
            || res.captureId() <= minCaptureId
            || (fresh && res.capturedAtNs() < callStartNs)) {
            throw new IllegalStateException("frame_stale");
        }
        return res;
    }

    public static byte[] capture(int maxEdge, float quality, long timeoutMs) {
        return captureFrame(maxEdge, quality, false, 0L, timeoutMs).jpegBytes();
    }
}
