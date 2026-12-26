package dev.minemate.mateforge.lifecycle;

import com.mojang.authlib.GameProfile;
import dev.minemate.mateforge.task.TaskScheduler;
import dev.minemate.mateforge.control.BotTarget;
import dev.minemate.mateforge.movement.MovementController;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.nio.file.*;

public final class MateSession implements AutoCloseable {
    public enum State {
        SPAWNING, ACTIVE, DEAD, RESPAWNING, DESPAWNING, OFFLINE;

        State next(State target) {
            boolean valid = switch (this) {
                case SPAWNING, RESPAWNING -> target == ACTIVE || target == DESPAWNING;
                case ACTIVE -> target == DEAD || target == DESPAWNING;
                case DEAD -> target == RESPAWNING || target == DESPAWNING;
                case DESPAWNING -> target == OFFLINE;
                case OFFLINE -> false;
            };
            if (!valid) throw new IllegalStateException(this + " -> " + target);
            return target;
        }
    }

    public final MateIdentityStore.Identity id;
    public final MateConnection connection;
    private final MinecraftServer server;
    private State state = State.SPAWNING;
    private ServerPlayer player;
    private MovementController movement;
    public final BotTarget target = new BotTarget(this);
    public final TaskScheduler tasks = new TaskScheduler(target);
    private int deathTick;
    private ServerLevel trackedLevel;
    private long trackedSection;
    private final Timings timings = new Timings();

    static final class Timings {
        static final int WARMUP = 40;
        private long samples, control, total, steady;

        void record(long elapsed, long nativeTime) {
            control += elapsed - nativeTime;
            total += elapsed;
            if (++samples > WARMUP) steady += elapsed;
        }

        Metrics snapshot() {
            long count = Math.max(1, samples);
            return new Metrics(control / 1e6 / count, total / 1e6 / count,
                steady / 1e6 / Math.max(1, samples - WARMUP), samples);
        }
    }

    public record Metrics(double avgControlTickMs, double avgTotalTickMs, double steadyTotalTickMs, long samples) {
        public boolean withinBudget() {
            return samples > Timings.WARMUP && avgControlTickMs < 1.0 && steadyTotalTickMs < 2.5;
        }

        public Map<String,Number> asMap() {
            return Map.of("avgControlTickMs", avgControlTickMs, "avgTotalTickMs", avgTotalTickMs,
                "steadyTotalTickMs", steadyTotalTickMs, "samples", samples);
        }
    }

    MateSession(MinecraftServer server, MateIdentityStore.Identity id) {
        this.server = server;
        this.id = id;
        connection = new MateConnection(server::getTickCount);
    }

    public State state() { return state; }
    public ServerPlayer player() { return player; }
    public MovementController movement() { return movement; }
    public long ticks() { return timings.samples; }
    public Metrics metrics() { return timings.snapshot(); }
    public boolean permissionsValid() {
        return MateManager.permissionsValid(server, player.getGameProfile(), player);
    }
    public Path data() {
        return server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id.uuid() + ".dat");
    }

    void login(GameProfile profile, ServerPlayer owner) {
        player = new ServerPlayer(server, server.overworld(), profile);
        if (Files.notExists(data())) firstSpawn(owner);
        server.getPlayerList().placeNewPlayer(connection, player);
        activate();
    }

    private void firstSpawn(ServerPlayer owner) {
        var level = server.overworld();
        BlockPos center = owner != null && owner.level() == level
            ? owner.blockPosition() : level.getSharedSpawnPos();
        for (BlockPos pos : BlockPos.spiralAround(center, 8, Direction.EAST, Direction.SOUTH)) {
            if (pos.equals(center)) continue;
            BlockPos feet = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos);
            var floor = level.getBlockState(feet.below());
            if (!level.getWorldBorder().isWithinBounds(feet)
                || !floor.isFaceSturdy(level, feet.below(), Direction.UP)
                || !floor.isValidSpawn(level, feet.below(), player.getType())
                || !level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above())) continue;
            player.moveTo(feet.getX()+0.5, feet.getY(), feet.getZ()+0.5, 0, 0);
            return;
        }
        // Keep the vanilla constructor's spawn if the local search found nothing.
    }

    private void activate() {
        if (!permissionsValid() || player.connection == null || !connection.isConnected())
            throw new IllegalStateException("Invalid bot login or permissions");
        player.setGameMode(GameType.SURVIVAL);
        if (player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL)
            throw new IllegalStateException("Survival denied");
        movement = new MovementController(player);
        trackedLevel = player.serverLevel();
        trackedSection = SectionPos.asLong(player.blockPosition());
        player.connection.resetPosition();
        state = state.next(State.ACTIVE);
    }

    void tick() {
        long start = System.nanoTime();
        if (!permissionsValid() || !connection.isConnected())
            throw new IllegalStateException("Disconnected or privileged bot");
        connection.accept(player.connection);
        if (state == State.ACTIVE && player.isDeadOrDying()) {
            movement.stop();
            tasks.stop("death");
            MateManager.INSTANCE.events.emit("death", Map.of("player",id.name()));
            deathTick = server.getTickCount();
            state = state.next(State.DEAD);
        }
        if (state == State.DEAD) {
            if (server.getTickCount() - deathTick < 20) return;
            state = state.next(State.RESPAWNING);
            var listener = player.connection;
            listener.handleClientCommand(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
            if (listener.player == player || !listener.player.isAlive())
                throw new IllegalStateException("Native respawn failed");
            player = listener.player;
            activate();
            MateManager.INSTANCE.events.emit("respawn", Map.of("player",id.name()));
            return;
        }
        if (player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL)
            throw new IllegalStateException("Unexpected mode");
        Vec3 before = player.position();
        var level = player.serverLevel();
        tasks.tick();
        movement.input();
        long nativeStart = System.nanoTime();
        player.doTick();
        long nativeTime = System.nanoTime() - nativeStart;
        if (level == player.serverLevel() && !player.isPassenger() && connection.pending() == 0) {
            Vec3 d = player.position().subtract(before);
            player.doCheckFallDamage(d.x, d.y, d.z, player.onGround());
        }
        // Compare with the last update so teleports between ticks are covered too.
        var current = player.serverLevel();
        long section = SectionPos.asLong(player.blockPosition());
        if (trackedLevel != current || trackedSection != section) {
            current.getChunkSource().move(player);
            trackedLevel = current;
            trackedSection = section;
        }
        player.connection.resetPosition();
        timings.record(System.nanoTime() - start, nativeTime);
    }

    @Override public void close() {
        if (state == State.OFFLINE || state == State.DESPAWNING) return;
        state = state.next(State.DESPAWNING);
        try {
            tasks.stop("despawn");
            if (movement != null) movement.stop();
            if (player != null && player.connection != null &&
                server.getPlayerList().getPlayers().contains(player)) {
                try { player.closeContainer(); }
                finally { player.connection.onDisconnect(Component.literal("MateForge despawn")); }
            }
        } finally {
            state = state.next(State.OFFLINE);
            connection.finish();
        }
    }
}
