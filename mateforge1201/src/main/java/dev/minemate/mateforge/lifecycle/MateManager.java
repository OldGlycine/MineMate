package dev.minemate.mateforge.lifecycle;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;
import dev.minemate.mateforge.control.*;
import net.minecraftforge.common.util.FakePlayer;

public final class MateManager {
    public static final MateManager INSTANCE = new MateManager();
    private final Map<String,MateSession> bots = new LinkedHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong controlGen = new java.util.concurrent.atomic.AtomicLong(1);
    public dev.minemate.mateforge.bridge.EventStream events;
    public volatile MateSession primary;
    private MinecraftServer server;
    private volatile TakeoverTarget takeover;

    public static boolean cheatsEnabled(MinecraftServer server) {
        return server != null && (server.getWorldData().getAllowCommands()
            || server.getPlayerList().isAllowCheatsForAllPlayers());
    }
    public static boolean allowBotTeleportToPlayer(boolean cheatsEnabled, boolean isBotMode, boolean targetIsRealHuman) {
        return cheatsEnabled && isBotMode && targetIsRealHuman;
    }

    public long controlGeneration() { return controlGen.get(); }
    public long bumpControlGeneration() { return controlGen.incrementAndGet(); }

    public ControlTarget target() {
        var human=takeover;
        var bot=primary;
        return human!=null ? human : bot==null ? null : bot.target;
    }
    public boolean real(ServerPlayer p) {
        return p!=null && p.server==server && !(p instanceof FakePlayer) && !p.hasDisconnected()
            && server.getPlayerList().getPlayer(p.getUUID())==p
            && bots.values().stream().noneMatch(b -> b.player()==p);
    }
    static boolean allowed(boolean real,boolean owner,int opLevel) {
        return real && (owner || opLevel>=2);
    }
    public boolean authorized(ServerPlayer p) {
        if (!real(p)) return false;
        var profile=p.getGameProfile();
        var op=server.getPlayerList().getOps().get(profile);
        return allowed(true,server.isSingleplayerOwner(profile),op==null ? 0 : op.getLevel());
    }
    private List<ServerPlayer> humans() {
        return server.getPlayerList().getPlayers().stream().filter(this::real).toList();
    }
    public Map<String,Object> controlState() {
        var t=target();
        var data=new LinkedHashMap<String,Object>();
        data.put("controlMode",t==null ? "offline" : t.mode());
        data.put("controlledPlayer",t==null ? null : t.name());
        data.put("hostPlayers",humans().stream().map(p -> p.getGameProfile().getName()).toList());
        data.put("movementAvailable",t!=null && t.movement().available());
        data.put("controlGeneration",controlGeneration());
        return data;
    }
    public void takeover(boolean enable,String name) {
        if (!enable) {
            if (takeover != null) release("takeover_off");
            else bumpControlGeneration(); // Invalidates any in-flight pending takeover acquisition even if idle!
            return;
        }
        ServerPlayer p;
        if (name.isBlank()) {
            var online=humans();
            if (online.size()!=1) throw new IllegalArgumentException("specify_unique_player");
            p=online.get(0);
        } else p=server.getPlayerList().getPlayerByName(name);
        if (!authorized(p) || !p.isAlive()) throw new IllegalArgumentException("takeover_denied");
        if (takeover!=null && takeover.player()==p && takeover.active()) return;
        release("target_changed");
        if (primary!=null) primary.target.stop("takeover");
        takeover=new TakeoverTarget(p);
        long gen = bumpControlGeneration();
        if (events!=null) events.emit("takeover_changed", Map.of(
            "enabled", true,
            "player", p.getGameProfile().getName(),
            "reason", "enabled",
            "controlGeneration", gen
        ));
    }
    private void release(String reason) {
        var old=takeover;
        takeover=null;
        if (old!=null) {
            long gen = bumpControlGeneration();
            old.release(reason);
            if (events!=null) events.emit("takeover_changed", Map.of(
                "enabled", false,
                "player", old.name(),
                "reason", reason,
                "controlGeneration", gen
            ));
        }
    }
    public void checkControl() {
        if (takeover!=null && !takeover.active()) release(takeover.inactiveReason());
    }

    private int lastTick, errors;

    private MateManager() {}
    public int errors() { return errors; }
    public Collection<MateSession> all() { return List.copyOf(bots.values()); }
    public MateSession find(String name) { return bots.get(MateIdentityStore.key(name)); }

    public void start(MinecraftServer server) {
        this.server = server;
        bumpControlGeneration();
        events = new dev.minemate.mateforge.bridge.EventStream();
        lastTick = -1;
        errors = 0;
        for (var id : MateIdentityStore.get(server).all()) {
            if (id.autoSpawn()) {
                try { spawn(id.name(), server.getPlayerList().getPlayer(id.ownerUuid())); }
                catch (RuntimeException ex) { failed(ex); }
            }
        }
    }

    static boolean permissionsValid(MinecraftServer server, GameProfile profile, ServerPlayer player) {
        var list = server.getPlayerList();
        // Vanilla isOp also returns true for every LAN player with shared cheats.
        if (!server.isDedicatedServer() && server.isSingleplayer() && list.isAllowCheatsForAllPlayers())
            return list.getOps().get(profile) == null && !server.isSingleplayerOwner(profile);
        return !list.isOp(profile) && server.getProfilePermissions(profile) == 0
            && (player == null || !player.hasPermissions(1));
    }

    public MateSession spawn(String name, ServerPlayer owner) {
        String key = MateIdentityStore.key(name);
        var list = server.getPlayerList();
        if (bots.containsKey(key) || list.getPlayerByName(name) != null
            || (server.getSingleplayerProfile() != null && server.getSingleplayerProfile().getName().equalsIgnoreCase(name)))
            throw new IllegalArgumentException("Name in use");
        var id = MateIdentityStore.get(server).resolve(name, owner == null ? new UUID(0,0) : owner.getUUID());
        var profile = new GameProfile(id.uuid(), id.name());
        if (list.getPlayer(id.uuid()) != null || !permissionsValid(server, profile, null)
            || bots.values().stream().anyMatch(b -> b.id.uuid().equals(id.uuid())))
            throw new IllegalArgumentException("Duplicate or privileged profile");
        var bot = new MateSession(server, id);
        bots.put(key, bot);
        try {
            bot.login(profile, owner);
            if (primary == null) {
                primary = bot;
                BotFrameCapture.onWorldReset();
                long gen = bumpControlGeneration();
                if (events != null) events.emit("control_changed", Map.of("reason", "bot_spawned", "player", bot.id.name(), "controlGeneration", gen));
            }
            return bot;
        } catch (RuntimeException | Error ex) {
            bots.remove(key);
            try { bot.close(); } catch (RuntimeException cleanup) { ex.addSuppressed(cleanup); }
            throw ex;
        }
    }

    public void despawn(String name) {
        var bot = bots.remove(MateIdentityStore.key(name));
        boolean wasPrimary = (bot == primary);
        if (wasPrimary) {
            primary = bots.values().stream().findFirst().orElse(null);
            BotFrameCapture.onWorldReset();
        }
        if (bot != null) {
            bot.close();
            if (wasPrimary) {
                long gen = bumpControlGeneration();
                if (events != null) events.emit("control_changed", Map.of("reason", "bot_despawned", "player", bot.id.name(), "controlGeneration", gen));
            }
        }
    }

    public void tickAll(MinecraftServer current) {
        if (current != server || server.getTickCount() == lastTick) return;
        lastTick = server.getTickCount();
        checkControl();
        if (takeover!=null) takeover.tasks().tick();
        for (var bot : all()) {
            try { bot.tick(); }
            catch (RuntimeException ex) {
                failed(ex);
                remove(bot);
            }
        }
    }

    private void failed(RuntimeException ex) {
        errors++;
        LogUtils.getLogger().error("MateForge session error", ex);
    }

    private void remove(MateSession bot) {
        try { despawn(bot.id.name()); } catch (RuntimeException ex) { failed(ex); }
    }

    public void onServerStopping() {
        bumpControlGeneration();
        FrameCapture.onWorldReset();
        BotFrameCapture.onWorldReset();
        ControlFrame.setTaskActive(false);
        if (events != null) events.closeAll();
        release("server_stopping");
        all().forEach(this::remove);
        server = null;
    }
}
