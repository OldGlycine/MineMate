package dev.minemate.mateforge.movement;

import net.minecraft.core.BlockPos;

public record BotMovementDriver(MovementController controller) implements MovementDriver {
    public void walkTo(double x,double z) { controller.walkTo(x,z); }
    public void step(BlockPos next,boolean unstick) { controller.step(next,unstick,true); }
    @Override public void step(BlockPos next,boolean unstick,boolean finalWaypoint) { controller.step(next,unstick,finalWaypoint); }
    public void lookAt(double x,double y,double z) { controller.lookAt(x,y,z); }
    public void swing() { controller.swing(); }
    public void stop() { controller.stop(); }
}
