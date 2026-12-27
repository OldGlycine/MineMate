package dev.minemate.mateforge.control;

import java.util.UUID;
import java.util.concurrent.atomic.*;

/** In-process mailbox. No client types, packets, game objects or mutable input references. */
public record ControlFrame(long sessionId, UUID targetUuid, long generation, long expiresAt,
                           float forward, float left, boolean jump, boolean sneak,
                           float yaw, float pitch, boolean swing) {
    public static final long HEARTBEAT_TIMEOUT_NS = 5_000_000_000L;
    private static final AtomicLong NEXT = new AtomicLong();
    private static final AtomicLong PAUSE_SEQ = new AtomicLong();
    private static final AtomicBoolean CLOSE_SCREEN = new AtomicBoolean(false);
    private static final AtomicReference<ControlFrame> CURRENT = new AtomicReference<>();
    private static volatile Heartbeat local;
    private static volatile boolean taskActive;
    private static volatile long lastInputAckNs;
    private static volatile String lastRevokeReason = "";
    private static volatile String imeStatus = "uninitialized";
    public static void setImeStatus(String status) { imeStatus = status == null ? "unknown" : status; }
    public static String imeStatus() { return imeStatus; }

    public record Heartbeat(UUID player, long at, boolean alive, boolean paused, boolean screenOpen, boolean windowActive) {}

    public static void heartbeat(UUID player) {
        heartbeat(player, true, false, false, true);
    }
    public static void heartbeat(UUID player, boolean alive, boolean paused, boolean screenOpen, boolean windowActive) {
        if (player != null && alive && (paused || screenOpen)) {
            PAUSE_SEQ.incrementAndGet();
        }
        local = (player == null || !alive) ? null
            : new Heartbeat(player, System.nanoTime(), true, paused, screenOpen, windowActive);
    }
    /** Monotonic counter incremented whenever client reports paused or GUI screenOpen (survives zero-tick server pauses). */
    public static long suspensionSeq() {
        return PAUSE_SEQ.get();
    }
    public static boolean connected(UUID player) {
        return connectedAt(player, System.nanoTime());
    }
    static boolean connectedAt(UUID player, long now) {
        var h = local;
        return h != null && h.alive && h.player.equals(player) && now - h.at < HEARTBEAT_TIMEOUT_NS;
    }
    public static boolean isPaused(UUID player) {
        var h = local;
        return connected(player) && h != null && h.paused;
    }
    public static boolean isScreenOpen(UUID player) {
        var h = local;
        return connected(player) && h != null && h.screenOpen;
    }
    public static void requestCloseScreen() { CLOSE_SCREEN.set(true); }
    public static boolean consumeCloseScreenRequest() { return CLOSE_SCREEN.getAndSet(false); }
    public static void setTaskActive(boolean active) { taskActive = active; }
    public static boolean taskActive() { return taskActive; }
    public static void markInputApplied() { lastInputAckNs = System.nanoTime(); }
    public static long lastInputAckNs() { return lastInputAckNs; }
    static void resetForTest() {
        CURRENT.set(null);
        local = null;
        taskActive = false;
        lastInputAckNs = 0;
        lastRevokeReason = "";
        PAUSE_SEQ.set(0);
        CLOSE_SCREEN.set(false);
    }

    public static ControlFrame begin(UUID player) {
        lastRevokeReason = "";
        var frame=new ControlFrame(NEXT.incrementAndGet(),player,0,0,0,0,false,false,0,0,false);
        CURRENT.set(frame);
        return frame;
    }
    public static String lastRevokeReason() { return lastRevokeReason; }
    public static ControlFrame current() { return CURRENT.get(); }
    public boolean valid() {
        var f=current();
        return f!=null && sessionId==f.sessionId && targetUuid.equals(f.targetUuid) && generation==f.generation;
    }
    public boolean live() { return liveAt(System.nanoTime()); }
    boolean liveAt(long now) { return expiresAt!=0 && expiresAt-now>0 && current()==this; }
    public void revoke() {
        revoke("control_revoked");
    }
    public void revoke(String reason) {
        String r = (reason == null || reason.isBlank()) ? "control_revoked" : reason;
        var prev = CURRENT.getAndUpdate(f -> f!=null && f.sessionId==sessionId ? null : f);
        if (prev != null && prev.sessionId == sessionId) {
            lastRevokeReason = r;
        }
    }
    public ControlFrame halt() {
        var next=new ControlFrame(sessionId,targetUuid,generation+1,0,0,0,false,false,0,0,false);
        var old=current();
        return valid() && CURRENT.compareAndSet(old,next) ? next : null;
    }
    public boolean publish(float forward,float left,boolean jump,boolean sneak,float yaw,float pitch,boolean swing) {
        var next=new ControlFrame(sessionId,targetUuid,generation,System.nanoTime()+175_000_000L,
            forward,left,jump,sneak,yaw,pitch,swing);
        var old=current();
        return valid() && CURRENT.compareAndSet(old,next);
    }
}
