package dev.minemate.mateforge.control;

import dev.minemate.mateforge.lifecycle.MateSession;
import dev.minemate.mateforge.movement.*;
import dev.minemate.mateforge.task.TaskScheduler;
import net.minecraft.server.level.ServerPlayer;

public record BotTarget(MateSession session) implements ControlTarget {
    public ServerPlayer player() { return session.player(); }
    public TaskScheduler tasks() { return session.tasks; }
    public MovementDriver movement() { return new BotMovementDriver(session.movement()); }
    public boolean active() { return session.state()==MateSession.State.ACTIVE; }
}
