package dev.minemate.mateforge.movement;

import net.minecraft.core.BlockPos;

public interface MovementDriver {
    default boolean valid() { return available(); }
    default boolean available() { return true; }
    default boolean paused() { return false; }
    default boolean screenOpen() { return false; }
    default void requireMovement() {
        if (!available()) throw new IllegalStateException("movement_bridge_unavailable");
    }
    void walkTo(double x,double z);
    void step(BlockPos next,boolean unstick);
    default void step(BlockPos next,boolean unstick,boolean finalWaypoint) { step(next,unstick); }
    void lookAt(double x,double y,double z);
    void swing();
    default void completed() { stop(); }
    void stop();
}
