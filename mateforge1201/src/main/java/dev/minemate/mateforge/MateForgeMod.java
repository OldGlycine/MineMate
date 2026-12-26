package dev.minemate.mateforge;

import com.mojang.logging.LogUtils;
import dev.minemate.mateforge.bridge.MateHttpServer;
import dev.minemate.mateforge.commands.MateCommands;
import dev.minemate.mateforge.lifecycle.MateManager;
import dev.minemate.mateforge.test.Phase0SelfTestRunner;
import dev.minemate.mateforge.test.Phase1SelfTestRunner;
import dev.minemate.mateforge.recipe.RecipeIndex;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PermissionsChangedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod;

@Mod("mateforge")
public final class MateForgeMod {
    private final MateManager manager = MateManager.INSTANCE;
    private MinecraftServer server;
    private MateHttpServer telemetry;
    private Phase0SelfTestRunner runner;
    private Phase1SelfTestRunner phase1;
    private volatile boolean recipesDirty;
    private String pendingSpawn = "";

    public MateForgeMod() {
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(this::commands);
        bus.addListener(this::reload);
        bus.addListener(this::synced);
        bus.addListener(EventPriority.LOWEST,this::damage);
        bus.addListener(EventPriority.LOWEST,this::chat);
        bus.addListener(this::start);
        bus.addListener(this::pickup);
        bus.addListener(this::guardPermissions);
        bus.addListener(this::tick);
        bus.addListener(this::stop);
    }

    private void commands(RegisterCommandsEvent event) { MateCommands.register(event.getDispatcher(),this); }

    private void guardPermissions(PermissionsChangedEvent event) {
        if (event.getNewLevel() > 0 && manager.all().stream().anyMatch(b -> b.player() == event.getEntity()))
            event.setCanceled(true);
    }

    private void reload(AddReloadListenerEvent event) {
        // Resolve the live recipe manager only after the replacement resources have been installed.
        event.addListener((ResourceManagerReloadListener) resources -> recipesDirty = true);
    }

    private void synced(net.minecraftforge.event.OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) recipesDirty = true;
    }

    private void chat(ServerChatEvent event) {
        if (server != null && event.getPlayer().server == server)
            manager.events.chat(event.getUsername(),event.getMessage().getString(),
                manager.primary != null && manager.primary.player() == event.getPlayer());
    }

    private void pickup(net.minecraftforge.event.entity.player.PlayerEvent.ItemPickupEvent event) {
        var bot = manager.target();
        if (bot == null || bot.player() != event.getEntity()) return;
        var task = bot.tasks().active();
        if (task != null) task.pickup(event.getOriginalEntity().getId(),event.getStack().getCount());
    }

    private void damage(LivingDamageEvent event) {
        var bot = manager.target();
        if (bot != null && bot.player() == event.getEntity() && event.getAmount()>0)
            manager.events.emit("damage", Map.of("player",bot.name(),"amount",event.getAmount(),
                "health",Math.max(0,bot.player().getHealth()-event.getAmount())));
    }

    private void start(ServerStartedEvent event) {
        server = event.getServer();
        manager.start(server);
        recipesDirty = false;
        RecipeIndex.rebuild(server);
        pendingSpawn = System.getProperty("mateforge.autospawn", "").trim();
        try { telemetry = new MateHttpServer(server); }
        catch (Exception e) { LogUtils.getLogger().error("Telemetry unavailable",e); }
        String mode = System.getProperty("mateforge.autoselftest","");
        if (Phase1SelfTestRunner.supports(mode))
            phase1 = new Phase1SelfTestRunner(server,telemetry,mode);
        if (mode.equals("quick") || mode.equals("full")) test(mode,true);
    }

    public boolean testing() { return runner != null || phase1 != null; }

    public void test(String mode, boolean automatic) {
        if (testing() || server == null || manager.target()!=null)
            throw new IllegalStateException("Selftest needs an idle server without existing mates");
        runner = new Phase0SelfTestRunner(server,telemetry,mode,automatic);
    }

    private void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer() != server) return;
        if (recipesDirty) {
            recipesDirty = false;
            RecipeIndex.rebuild(server);
        }
        if (!testing() && !pendingSpawn.isEmpty()) {
            var owner = server.isDedicatedServer() ? null : server.getPlayerList().getPlayers().stream()
                .filter(p -> server.isSingleplayerOwner(p.getGameProfile())).findFirst().orElse(null);
            if (owner != null || server.isDedicatedServer()) {
                String name = pendingSpawn;
                pendingSpawn = "";
                try {
                    if (manager.find(name) == null) manager.spawn(name, owner);
                } catch (RuntimeException ex) {
                    LogUtils.getLogger().warn("MateForge autospawn failed for {}", name, ex);
                }
            }
        }
        manager.tickAll(server);
        if (telemetry != null && server.getTickCount()%20==0) {
            try { telemetry.updatePlayer(); }
            catch (java.io.IOException ex) { LogUtils.getLogger().warn("Discovery update",ex); }
        }
        if (phase1 != null && phase1.tick()) phase1 = null;
        if (runner != null && runner.tick()) runner = null;
    }

    private void stop(ServerStoppingEvent event) {
        if (phase1 != null) phase1.abort();
        phase1 = null;
        if (runner != null) runner.abort();
        runner = null;
        manager.onServerStopping();
        try { if (telemetry != null) telemetry.close(); }
        catch (Exception ex) { LogUtils.getLogger().warn("Telemetry cleanup",ex); }
        server = null;
        telemetry = null;
    }
}
