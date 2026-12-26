package dev.minemate.mateforge.control;

import dev.minemate.mateforge.task.TaskScheduler;
import dev.minemate.mateforge.movement.MovementDriver;
import net.minecraft.server.level.ServerPlayer;

/** Skills have no access to login, native ticking, respawn or logout. */
public sealed interface ControlTarget permits BotTarget, TakeoverTarget {
    ServerPlayer player();
    TaskScheduler tasks();
    MovementDriver movement();
    boolean active();
    default String name() { return player().getGameProfile().getName(); }
    default String mode() { return this instanceof BotTarget ? "bot" : "takeover"; }
    default void stop(String reason) {
        tasks().stop(reason);
        movement().stop();
    }
}
