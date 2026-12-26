package dev.minemate.mateforge.movement;

import dev.minemate.mateforge.control.ControlFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

public final class ClientInputDriver implements MovementDriver {
    private final ServerPlayer p;
    private ControlFrame lease;
    private float yaw,pitch;

    public ClientInputDriver(ServerPlayer player) {
        p=player;
        lease=ControlFrame.begin(p.getUUID());
        yaw=p.getYRot();
        pitch=p.getXRot();
    }
    public boolean valid() { return lease!=null && lease.valid(); }
    public void revoke() { if (lease!=null) lease.revoke(); }
    public boolean available() { return valid() && ControlFrame.connected(p.getUUID()); }
    @Override public boolean paused() { return valid() && ControlFrame.isPaused(p.getUUID()); }
    @Override public boolean screenOpen() { return valid() && ControlFrame.isScreenOpen(p.getUUID()); }
    @Override public void requireMovement() {
        if (!valid()) throw new IllegalStateException("control_revoked");
        if (!ControlFrame.connected(p.getUUID())) throw new IllegalStateException("movement_bridge_unavailable");
    }
    public static float smoothYaw(float current, float target, float maxStepDeg) {
        float diff = ((target - current) % 360f + 540f) % 360f - 180f;
        if (Math.abs(diff) <= maxStepDeg) return target;
        return current + Math.copySign(maxStepDeg, diff);
    }
    private void move(double x,double z,boolean jump,boolean finalWaypoint) {
        requireMovement();
        double dx=x-p.getX(), dz=z-p.getZ();
        double dist=Math.hypot(dx,dz);
        var curFrame = ControlFrame.current();
        if (curFrame == null || !curFrame.live()) {
            yaw = p.getYRot();
        }
        float targetYaw = dist > 0.08 ? MovementController.yaw(dx,dz) : yaw;
        yaw = smoothYaw(yaw, targetYaw, 28f);
        pitch = p.getXRot();
        float yawErr = Math.abs(((targetYaw - yaw) % 360f + 540f) % 360f - 180f);
        float baseForward = finalWaypoint ? (float)Math.min(1.0, dist * 1.8) : 1.0f;
        float forward = yawErr > 75f ? Math.min(baseForward, 0.35f) : baseForward;
        if (!lease.publish(forward,0,jump,false,yaw,pitch,false)) throw new IllegalStateException("control_revoked");
    }
    public void walkTo(double x,double z) { move(x,z,false,true); }
    public void step(BlockPos next,boolean unstick) { step(next,unstick,true); }
    @Override public void step(BlockPos next,boolean unstick,boolean finalWaypoint) {
        boolean swimUp = p.isUnderWater() || (p.isInWater() && next.getY() + 0.6 >= p.getY());
        move(next.getX()+.5,next.getZ()+.5,unstick || next.getY()>p.getY()+.55 || swimUp,finalWaypoint);
    }
    public void lookAt(double x,double y,double z) {
        yaw=MovementController.yaw(x-p.getX(),z-p.getZ());
        pitch=(float)Math.toDegrees(Math.atan2(p.getEyeY()-y,Math.hypot(x-p.getX(),z-p.getZ())));
        if (available()) lease.publish(0,0,false,false,yaw,pitch,false);
    }
    public void swing() {
        if (available()) lease.publish(0,0,false,false,yaw,pitch,true);
        else if (valid()) p.swing(InteractionHand.MAIN_HAND,true);
    }
    public void completed() {
        // Let the local player consume a final, stationary swing once. Never keep walking.
        var frame=ControlFrame.current();
        if (frame==null || !frame.live() || !frame.swing() || frame.forward()!=0 || frame.left()!=0
            || frame.jump() || frame.sneak()) stop();
    }
    public void stop() {
        if (!valid()) return;
        lease=lease.halt();
    }
}
