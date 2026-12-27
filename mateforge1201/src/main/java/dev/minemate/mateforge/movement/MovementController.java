package dev.minemate.mateforge.movement;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;

public final class MovementController {
    private final ServerPlayer player;
    private boolean walking, jumping, precise;
    private double x, z, dx, dz;

    public MovementController(ServerPlayer player) { this.player = player; }

    public void look(float yaw, float pitch) {
        player.setYRot(Mth.wrapDegrees(yaw));
        player.setYHeadRot(player.getYRot());
        player.setXRot(Mth.clamp(pitch, -90, 90));
    }

    public void lookAt(double x, double y, double z) {
        double a = x - player.getX(), b = z - player.getZ();
        look(yaw(a, b), (float)Math.toDegrees(Math.atan2(player.getEyeY() - y, Math.hypot(a, b))));
    }

    public static float yaw(double x, double z) { return (float)Math.toDegrees(Math.atan2(-x, z)); }

    public void walk(double blocks, float yaw) {
        double angle = Math.toRadians(yaw);
        walkTo(player.getX() - Math.sin(angle) * blocks, player.getZ() + Math.cos(angle) * blocks);
    }

    public void walkTo(double x, double z) {
        precise = false;
        this.x = x;
        this.z = z;
        dx = x - player.getX();
        dz = z - player.getZ();
        walking = dx != 0 || dz != 0;
    }

    public void step(net.minecraft.core.BlockPos next, boolean unstick) { step(next, unstick, true); }
    public void step(net.minecraft.core.BlockPos next, boolean unstick, boolean finalWaypoint) {
        walkTo(next.getX()+0.5,next.getZ()+0.5);
        precise = finalWaypoint;
        if (unstick || next.getY()>player.getY()+0.55 || player.isInWater() && next.getY()>=player.getY()) jump();
    }

    public void jump() { jumping = true; }
    public void swing() { player.swing(InteractionHand.MAIN_HAND); }
    public boolean walking() { return walking; }
    public void stop() {
        walking = jumping = false;
        input();
    }

    /** Survival remains active even when stop() clears task movement. */
    public static boolean shouldAutoFloat(boolean underWater, boolean inWater, boolean onGround,
                                          int airSupply, int maxAirSupply, boolean isFlying) {
        return !isFlying && (underWater || (inWater && (!onGround || airSupply < maxAirSupply)));
    }

    public void input() {
        double a = x - player.getX(), b = z - player.getZ();
        if (walking && (a * dx + b * dz <= 0 || Math.hypot(a,b) < 0.01)) walking = false;
        float yawErr = 0f;
        if (walking) {
            float targetYaw = yaw(a, b);
            float curYaw = player.getYRot();
            float smoothed = ClientInputDriver.smoothYaw(curYaw, targetYaw, 32f);
            yawErr = Math.abs(((targetYaw - smoothed) % 360f + 540f) % 360f - 180f);
            look(smoothed, player.getXRot());
        }
        player.xxa = 0;
        float baseForward = precise && player.onGround() ? (float)Math.min(1, Math.hypot(a,b) * 1.8) : 1f;
        player.zza = walking ? (yawErr > 75f ? Math.min(baseForward, 0.35f) : baseForward) : 0;
        boolean canSprint = walking && !precise && !player.isInWater() && yawErr < 35f
            && (player.getFoodData().getFoodLevel() > 6 || player.getAbilities().mayfly);
        player.setSprinting(canSprint);
        player.setShiftKeyDown(false);
        boolean autoFloat = shouldAutoFloat(player.isUnderWater(), player.isInWater(), player.onGround(),
            player.getAirSupply(), player.getMaxAirSupply(), player.getAbilities().flying);
        player.setJumping(jumping || autoFloat);
        jumping = false;
    }
}
