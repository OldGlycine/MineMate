package dev.minemate.mateforge.test;

import com.google.gson.*;
import com.mojang.logging.LogUtils;
import dev.minemate.mateforge.bridge.MateHttpServer;
import dev.minemate.mateforge.lifecycle.*;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraftforge.fml.ModList;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class Phase0SelfTestRunner {
    private static final List<String> CASES = List.of("spawn_visible","idle_stability","walk_10_blocks",
        "jump_and_fall","look_and_swing","pickup_and_xp","persistence_save_reload","death_and_respawn",
        "cycle_20x_no_leak","telemetry_http","mspt_overhead");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final MateManager manager = MateManager.INSTANCE;
    private final MinecraftServer server;
    private final MateHttpServer http;
    private final String mode;
    private final boolean automatic;
    private final String name = "MFTest_" + UUID.randomUUID().toString().substring(0,8);
    private final int errors;
    private final Map<String,Object> results = new LinkedHashMap<>();
    private final List<BlockPos> placed = new ArrayList<>();
    private MateSession bot;
    private ServerPlayer old;
    private Vec3 start, death;
    private int lastTick = -1;
    private int stage, age, cycles, peakQueue, apples, xp;
    private double height, previous, rollback;
    private long heap;
    private MateSession.Metrics timings;
    private boolean landed, falling;
    private ItemEntity drop;
    private CompletableFuture<Map<String,Object>> replies;

    public Phase0SelfTestRunner(MinecraftServer server, MateHttpServer http, String mode, boolean automatic) {
        this.server = server;
        this.http = http;
        this.mode = mode;
        this.automatic = automatic;
        this.errors = manager.errors();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private void result(boolean pass, Map<String,?> metrics, String error) {
        results.put(CASES.get(stage++),Map.of("pass",pass,"metrics",metrics,"error",error));
        age = 0;
    }

    private void check(boolean pass, Map<String,?> metrics) {
        result(pass, metrics, pass ? "" : "Acceptance condition failed");
    }

    public boolean tick() {
        if (lastTick == server.getTickCount()) return false;
        lastTick = server.getTickCount();
        try {
            age++;
            require(manager.errors() == errors,"Session exception, see server log");
            require(age <= (stage == 1 ? 18100 : 600),"Tick timeout at " + age);
            step();
            if (stage < CASES.size()) return false;
        } catch (Exception | LinkageError ex) {
            LogUtils.getLogger().error("Phase 0 step {}", stage, ex);
            result(false,Map.of("ticks",age),ex.toString());
        }
        finish();
        if (automatic) server.halt(false);
        return true;
    }

    public void abort() {
        if (stage < CASES.size()) result(false,Map.of("ticks",age),"Server stopping");
        finish();
    }

    private void step() throws Exception {
        if (stage == 0) {
            bot = manager.spawn(name,null);
            var p = bot.player();
            boolean listed = server.getPlayerList().getPlayer(p.getUUID()) == p;
            boolean channel = bot.connection.channel() instanceof EmbeddedChannel && bot.connection.isConnected();
            boolean survival = p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL;
            check(listed && survival && bot.permissionsValid() && channel && p.connection != null,
                Map.of("listed",listed,"channel",channel,"survival",survival,"hasPermissions2",p.hasPermissions(2),
                    "uuid",p.getUUID().toString()));
            return;
        }
        var p = bot.player();
        switch (stage) {
            case 1 -> {
                if (age == 1) platform(p);
                peakQueue = Math.max(peakQueue,bot.connection.queued());
                require(bot.connection.isConnected() && p.isAlive(),"Disconnected or died while idle");
                if (age >= (mode.equals("full") ? 18000 : 300)) {
                    check(peakQueue == 0 && bot.connection.pending() == 0 && bot.ticks() >= age && p.onGround(),
                        Map.of("ticks",age,"connected",true,"exceptions",manager.errors()-errors,
                            "maxQueued",peakQueue,"pendingAcks",bot.connection.pending()));
                    start = p.position();
                    bot.movement().walk(10,0);
                }
            }
            case 2 -> {
                double distance = p.getZ() - start.z;
                rollback = Math.max(rollback, previous - distance);
                previous = distance;
                if ((!bot.movement().walking() && p.getDeltaMovement().horizontalDistance() < 0.005) || age >= 160) {
                    check(distance >= 10 && distance < 11 && rollback < 0.03 && !bot.movement().walking()
                        && Math.abs(p.getX()-start.x)<0.1 && age < 160,
                        Map.of("blocks",distance,"maxRollback",rollback,"ticks",age));
                    start = p.position();
                    bot.movement().jump();
                }
            }
            case 3 -> {
                if (!landed) {
                    height = Math.max(height,p.getY()-start.y);
                    if (height > 0.5 && p.onGround()) {
                        landed = true;
                        p.setHealth(20);
                        positionFixture(p,p.position().add(0,5,0));
                    }
                } else {
                    if (!p.onGround()) falling = true;
                    if (falling && p.onGround()) {
                        check(p.getHealth() > 0 && p.getHealth() < 20 && p.fallDistance == 0 &&
                            Math.abs(start.y-p.getY()) < 0.01, Map.of("jumpHeight",height,"landed",true,
                                "dropBlocks",5,"health",p.getHealth(),"fallDistance",p.fallDistance));
                        p.setHealth(p.getMaxHealth());
                        bot.movement().look(76,-22);
                        bot.movement().swing();
                    }
                }
            }
            case 4 -> {
                check(p.swinging && Math.abs(p.getYHeadRot()-76)<0.1 && p.getXRot()==-22,
                    Map.of("swing",p.swinging,"yaw",p.getYHeadRot(),"pitch",p.getXRot()));
                apples = p.getInventory().countItem(Items.APPLE);
                xp = p.totalExperience;
                drop = new ItemEntity(p.level(),p.getX(),p.getY(),p.getZ(),new ItemStack(Items.APPLE,3));
                drop.setDeltaMovement(Vec3.ZERO);
                drop.setNoPickUpDelay();
                require(p.level().addFreshEntity(drop),"Could not create test drop");
                p.giveExperiencePoints(25);
            }
            case 5 -> {
                int count = p.getInventory().countItem(Items.APPLE) - apples;
                if (count == 3 || age > 80)
                    check(count == 3 && drop.isRemoved() && p.totalExperience == xp+25,
                        Map.of("apples",count,"xpDelta",p.totalExperience-xp,"ticks",age));
            }
            case 6 -> persistence(p);
            case 7 -> respawn(p);
            case 8 -> cycle();
            case 9 -> {
                if (http == null) { result(false, Map.of(),"HTTP unavailable"); return; }
                if (age == 1) {
                    bot = manager.spawn(name,null);
                    replies = CompletableFuture.supplyAsync(this::query);
                } else if (replies.isDone()) {
                    check(true, replies.join());
                    manager.despawn(name);
                }
            }
            case 10 -> check(timings.withinBudget(), timings.asMap());
        }
    }

    // Only test setup uses position packets. The measured walk, jump and descent use vanilla physics.
    private static void positionFixture(ServerPlayer p, Vec3 v) {
        p.setDeltaMovement(Vec3.ZERO);
        p.setOnGround(false);
        p.fallDistance = 0;
        p.connection.teleport(v.x,v.y,v.z,0,0);
    }

    private void platform(ServerPlayer p) {
        var level = server.overworld();
        require(level == p.level(),"Test bot must start in overworld");
        var base = new BlockPos(p.getBlockX(),level.getMaxBuildHeight()-16,p.getBlockZ());
        for (int x=-2;x<=2;x++) for (int z=-2;z<=14;z++) {
            var at = base.offset(x,0,z);
            for (int y=0;y<=8;y++) require(level.isEmptyBlock(at.above(y)),"Test lane obstructed");
            require(level.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState()),"Cannot place lane");
            placed.add(at);
        }
        positionFixture(p,Vec3.atBottomCenterOf(base.above()));
    }

    private void persistence(ServerPlayer p) throws Exception {
        timings = bot.metrics();
        var file = bot.data();
        var inventory = p.getInventory().save(new ListTag());
        var pos = p.position();
        var uuid = p.getUUID();
        int experience = p.totalExperience;
        float health = p.getHealth();
        manager.despawn(name);
        require(Files.isRegularFile(file) && Files.size(file)>0,"Player file missing");
        bot = manager.spawn(name,null);
        var loaded = bot.player();
        boolean sameInventory = inventory.equals(loaded.getInventory().save(new ListTag()));
        double delta = loaded.position().distanceTo(pos);
        check(uuid.equals(loaded.getUUID()) && sameInventory && loaded.totalExperience == experience &&
            loaded.getHealth() == health && delta < 0.001 && loaded.level() == p.level(),
            Map.of("bytes",Files.size(file),"uuidMatch",uuid.equals(loaded.getUUID()),
                "inventoryMatch",sameInventory,"xpBefore",experience,"xpAfter",loaded.totalExperience,
                "positionDelta",delta,"health",loaded.getHealth()));
    }

    private void respawn(ServerPlayer p) throws Exception {
        if (age == 45) {
            old = p;
            apples = p.getInventory().countItem(Items.APPLE);
            death = p.position();
            p.kill();
            require(p.isDeadOrDying(),"Kill cancelled");
        }
        if (old == null || old == p || bot.state() != MateSession.State.ACTIVE) return;
        int bodies = 0, found = p.getInventory().countItem(Items.APPLE);
        boolean corpse = ModList.get().isLoaded("corpse");
        boolean keep = server.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
        for (var e : server.overworld().getEntities((net.minecraft.world.entity.Entity)null,
                new AABB(death,death).inflate(6))) {
            if (e instanceof ItemEntity item && item.getItem().is(Items.APPLE)) found += item.getItem().getCount();
            if (BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getNamespace().equals("corpse")) {
                Object info = e.getClass().getMethod("getDeath").invoke(e);
                if (!p.getUUID().equals(info.getClass().getMethod("getPlayerUUID").invoke(info))) continue;
                bodies++;
                for (Object item : (Iterable<?>)info.getClass().getMethod("getAllItems").invoke(info))
                    if (item instanceof ItemStack stack && stack.is(Items.APPLE)) found += stack.getCount();
            }
        }
        boolean rebound = old.connection.player == p && server.getPlayerList().getPlayer(p.getUUID()) == p;
        check(rebound && p.isAlive() && apples >= 3 && found == apples && (!corpse || keep || bodies == 1),
            Map.of("alive",p.isAlive(),"rebound",rebound,"ticksAfterDeath",age-45,
                "corpseLoaded",corpse,"bodies",bodies,"applesBefore",apples,"applesAfter",found));
        manager.despawn(name);
        heap = used();
    }

    private static long used() {
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    private void cycle() {
        if (age % 6 == 1) bot = manager.spawn(name,null);
        if (age % 6 != 0) return;
        require(bot.ticks() == 5 && bot.connection.queued() == 0,"Incorrect cycle duration or queue");
        var uuid = bot.id.uuid();
        manager.despawn(name);
        require(!bot.connection.isConnected() && server.getPlayerList().getPlayer(uuid) == null &&
            server.getPlayerList().getPlayerByName(name) == null && manager.find(name)==null,"PlayerList residue");
        for (var level : server.getAllLevels())
            require(level.getEntity(uuid)==null && level.players().stream().noneMatch(p -> p.getUUID().equals(uuid)),
                "Ghost in " + level.dimension());
        if (++cycles == 20) check(true,Map.of("cycles",cycles,"ghosts",0,"residual",0,"heapDeltaBytes",used()-heap));
    }

    private Map<String,Object> query() {
        Map<String,Object> metrics = new LinkedHashMap<>();
        for (String path : List.of("/health","/state","/voxels")) {
            try {
                var conn = (HttpURLConnection)new URL(http.url + path).openConnection(Proxy.NO_PROXY);
                conn.setRequestProperty("Authorization",http.authorization());
                conn.setConnectTimeout(2000);
                conn.setReadTimeout(5000);
                conn.setInstanceFollowRedirects(false);
                try (var in = conn.getInputStream()) {
                    byte[] bytes = in.readAllBytes();
                    var o = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                    switch (path) {
                        case "/health" -> require(o.get("ok").getAsBoolean() && o.get("backend").getAsString()
                            .equals("forge-serverplayer") && o.getAsJsonArray("bots").size()==1 &&
                            o.has("modVersion") && o.has("msptAvg"),"health schema");
                        case "/state" -> require(o.get("connected").getAsBoolean() &&
                            o.get("player").getAsString().equals(name) && o.keySet().containsAll(List.of(
                                "pos","yaw","pitch","health","food","xpLevel","dimension","biome","heldItem",
                                "inventory","status","mspt","avgControlTickMs","avgTotalTickMs",
                                "steadyTotalTickMs","samples")),"state schema");
                        case "/voxels" -> {
                            var palette = o.getAsJsonArray("palette");
                            require(o.getAsJsonArray("blocks").size()==2475 && o.get("entities").isJsonArray()
                                && o.has("eye") && o.has("direction") && o.get("size").toString().equals("[15,11,15]"),
                                "voxels schema");
                            for (var index : o.getAsJsonArray("blocks"))
                                require(index.getAsInt()>=0 && index.getAsInt()<palette.size(),"palette index");
                        }
                    }
                    metrics.put(path,Map.of("status",conn.getResponseCode(),"bytes",bytes.length));
                } finally { conn.disconnect(); }
            } catch (Exception e) { throw new CompletionException(e); }
        }
        return metrics;
    }

    private void finish() {
        while (stage < CASES.size()) result(false,Map.of(),"Skipped after earlier failure");
        boolean cleaned = true;
        try {
            manager.despawn(name);
            var level = server.overworld();
            for (var pos : placed) if (level.getBlockState(pos).is(Blocks.STONE)) level.removeBlock(pos,false);
        } catch (RuntimeException ex) {
            cleaned = false;
            LogUtils.getLogger().error("Fixture cleanup failed",ex);
        }
        var report = Map.of("mode",mode,"tests",results,"cleaned",cleaned,
            "mods",ModList.get().getMods().stream().map(m -> m.getModId()).sorted().toList());
        Path target = server.getServerDirectory().toPath().resolve("mateforge_phase0_report.json");
        try {
            Files.writeString(target,GSON.toJson(report));
            LogUtils.getLogger().info("MateForge report {}",target.toAbsolutePath());
        } catch (Exception e) { LogUtils.getLogger().error("Could not write report",e); }
    }
}
