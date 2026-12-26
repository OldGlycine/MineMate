package dev.minemate.mateforge.bridge;

import dev.minemate.mateforge.lifecycle.*;
import dev.minemate.mateforge.control.BotTarget;
import dev.minemate.mateforge.recipe.RecipeIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.*;

final class StateSnapshot {
    private static final List<String> CAPABILITIES=List.of("recipe_search","block_inspection","use_block",
        "inspect_menu","menu_transfer","close_menu","list_quests","claim_reward","submit_quest");
    static boolean visibleNearby(boolean air,String id) {
        return !air && !"minecraft:bedrock".equals(id);
    }

    static Map<String,Object> snapshot(MinecraftServer server, String path) {
        var bots = MateManager.INSTANCE.all();
        float mspt = server.getAverageTickTime();
        if (path.equals("/health")) return MateHttpServer.health(bots.stream().map(b -> {
            var metrics = b.metrics();
            Map<String,Object> entry = new LinkedHashMap<>(metrics.asMap());
            entry.put("name", b.id.name());
            entry.put("uuid", b.id.uuid().toString());
            entry.put("status", b.state().name());
            entry.put("avgTickMs", metrics.avgTotalTickMs()); // Legacy total
            return entry;
        }).toList(), mspt);
        var bot=MateManager.INSTANCE.target();
        if (bot==null) {
            var offline = new LinkedHashMap<String,Object>();
            offline.putAll(MateManager.INSTANCE.controlState());
            offline.put("cheatsEnabled",MateManager.cheatsEnabled(server));
            offline.put("connected",false);
            offline.put("status","OFFLINE");
            offline.put("mspt",mspt);
            offline.put("backend","forge-serverplayer");
            offline.put("capabilities",CAPABILITIES);
            offline.put("inventory",Map.of());
            for (String field : List.of("craftableNow","nearbyBlocks","nearbyEntities","nearbyPlayers","path"))
                offline.put(field,List.of());
            offline.put("activeTask",null);
            offline.put("lastCompletedTask",null);
            offline.put("targetBlock",null);
            offline.put("lastChat",MateManager.INSTANCE.events.lastChat);
            offline.put("recentEvents",MateManager.INSTANCE.events.recent());
            return offline;
        }

        var p = bot.player();
        var level = p.serverLevel();
        Map<String,Object> data = new LinkedHashMap<>();
        data.putAll(MateManager.INSTANCE.controlState());
        data.put("connected", !(bot instanceof BotTarget b) || b.session().connection.isConnected());
        data.put("cheatsEnabled",MateManager.cheatsEnabled(server));
        data.put("player", bot.name());
        data.put("pos", pos(p.position()));
        data.put("yaw", p.getYRot());
        data.put("pitch", p.getXRot());
        data.put("dimension", level.dimension().location().toString());
        data.put("status", bot instanceof BotTarget b ? b.session().state().name() : "ACTIVE");
        data.put("mspt", mspt);
        {
            if (bot instanceof BotTarget b) data.putAll(b.session().metrics().asMap());
            data.put("health", p.getHealth());
            data.put("food", p.getFoodData().getFoodLevel());
            data.put("xpLevel", p.experienceLevel);
            data.put("biome", level.getBiome(p.blockPosition()).unwrapKey()
                .map(k -> k.location().toString()).orElse("unknown"));
            var held = p.getMainHandItem();
            data.put("heldItem", held.isEmpty() ? "none" : name(held) + "x" + held.getCount());
            Map<String,Integer> inventory = new TreeMap<>();
            for (var item : p.getInventory().items)
                if (!item.isEmpty()) inventory.merge(name(item), item.getCount(), Integer::sum);
            data.put("inventory", inventory);
            data.put("ok",true);
            data.put("backend","forge-serverplayer");
            data.put("capabilities",CAPABILITIES);
            data.put("timeOfDay",level.getDayTime()%24000);
            data.put("isDay",level.isDay());
            var events = MateManager.INSTANCE.events;
            data.put("lastChat",events.lastChat);
            data.put("recentEvents",events.recent());
            var active = bot.tasks().active();
            var last = bot.tasks().last();
            data.put("activeTask",active==null ? null : active.snapshot());
            data.put("lastCompletedTask",last==null ? null : last.snapshot());
            data.put("path",bot.tasks().path());
            data.put("targetBlock",active==null ? null : active.target);
            if (path.equals("/state")) {
                data.put("craftableNow",RecipeIndex.current.craftable(p));
                var blocks = new LinkedHashSet<String>();
                var interactables = new ArrayList<Map<String,Object>>();
                var originPos = p.blockPosition();
                for (var at : BlockPos.withinManhattan(originPos,7,4,7)) {
                    if (!level.hasChunkAt(at)) continue;
                    var state = level.getBlockState(at);
                    String id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (!visibleNearby(state.isAir(),id)) continue;
                    String shortId = id.replace("minecraft:", "");
                    if (blocks.size()<25) blocks.add(shortId);
                    if (level.getBlockEntity(at)!=null || state.getMenuProvider(level,at)!=null) {
                        interactables.add(Map.of("id",shortId,"x",at.getX(),"y",at.getY(),"z",at.getZ(),
                            "dist",Math.round(Math.sqrt(originPos.distSqr(at))*10.0)/10.0));
                    }
                }
                interactables.sort(Comparator.comparingDouble(m -> ((Number)m.get("dist")).doubleValue()));
                if (interactables.size()>16) interactables = new ArrayList<>(interactables.subList(0,16));
                data.put("nearbyBlocks",List.copyOf(blocks));
                data.put("nearbyInteractables",interactables);
                var entities = new ArrayList<Object>();
                var players = new ArrayList<Object>();
                level.getEntities(p,p.getBoundingBox().inflate(24)).stream()
                    .sorted(Comparator.comparingDouble(e -> e.distanceToSqr(p))).forEach(e -> {
                        if (e instanceof Player && players.size()<32)
                            players.add(Map.of("name",e.getName().getString(),"pos",pos(e.position()),"dist",e.distanceTo(p)));
                        else if (!(e instanceof Player) && entities.size()<32)
                            entities.add(Map.of("name",BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().replace("minecraft:", ""),
                                "hostile",e instanceof Enemy,"pos",pos(e.position()),"dist",e.distanceTo(p)));
                    });
                data.put("nearbyEntities",entities);
                data.put("nearbyPlayers",players);
                return data;
            }
        }
        BlockPos origin = p.blockPosition().offset(-7,-5,-7);
        data.put("origin", List.of(origin.getX(),origin.getY(),origin.getZ()));
        data.put("size", List.of(15,11,15));
        data.put("order","YZX");
        data.put("eye", pos(p.getEyePosition()));
        data.put("direction", pos(p.getLookAngle()));
        Map<String,Integer> palette = new LinkedHashMap<>();
        int[] blocks = new int[15*11*15];
        int i = 0;
        for (int y = 0; y < 11; y++) for (int z = 0; z < 15; z++) for (int x = 0; x < 15; x++) {
            var at = origin.offset(x,y,z);
            String key = level.hasChunkAt(at)
                ? BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).toString() : "unknown";
            blocks[i++] = palette.computeIfAbsent(key, k -> palette.size());
        }
        data.put("palette", List.copyOf(palette.keySet()));
        data.put("blocks", blocks);
        data.put("entities", level.getEntities(p, p.getBoundingBox().inflate(12)).stream()
            .limit(96).map(e -> Map.of("type",BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString(),
                "id",e.getId(),"pos",pos(e.position()),"yaw",e.getYRot(),"pitch",e.getXRot())).toList());
        return data;
    }

    private static String name(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
    }

    private static Map<String,Double> pos(Vec3 v) { return Map.of("x",v.x,"y",v.y,"z",v.z); }

}
