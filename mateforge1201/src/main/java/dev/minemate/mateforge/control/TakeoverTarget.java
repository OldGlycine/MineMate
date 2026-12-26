package dev.minemate.mateforge.control;

import dev.minemate.mateforge.movement.ClientInputDriver;
import dev.minemate.mateforge.task.TaskScheduler;
import dev.minemate.mateforge.lifecycle.MateManager;
import net.minecraft.server.level.*;

public final class TakeoverTarget implements ControlTarget {
    private final ServerPlayer player;
    private final ServerLevel level;
    private final ClientInputDriver movement;
    private final TaskScheduler tasks=new TaskScheduler(this);

    public TakeoverTarget(ServerPlayer player) {
        if (!MateManager.INSTANCE.authorized(player) || !player.isAlive())
            throw new IllegalArgumentException("takeover_denied");
        this.player=player;
        level=player.serverLevel();
        movement=new ClientInputDriver(player);
    }
    public ServerPlayer player() { return player; }
    public TaskScheduler tasks() { return tasks; }
    public ClientInputDriver movement() { return movement; }
    public boolean active() {
        return movement.valid() && player.isAlive() && player.serverLevel()==level
            && MateManager.INSTANCE.authorized(player);
    }
    /** Exact cause when active() becomes false so clients distinguish player death/dimension change from manual input. */
    public String inactiveReason() {
        if (!player.isAlive()) return "player_died";
        if (player.serverLevel()!=level) return "dimension_changed";
        if (!MateManager.INSTANCE.authorized(player)) return "takeover_denied";
        String r = ControlFrame.lastRevokeReason();
        return (r == null || r.isBlank()) ? "control_revoked" : r;
    }
    public void release(String reason) {
        movement.revoke();
        tasks.stop(reason);
    }
}
