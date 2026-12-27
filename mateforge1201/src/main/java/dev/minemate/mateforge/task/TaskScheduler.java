package dev.minemate.mateforge.task;

import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import dev.minemate.mateforge.lifecycle.*;
import dev.minemate.mateforge.control.ControlFrame;
import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.control.TakeoverTarget;
import dev.minemate.mateforge.movement.NavigationService;
import dev.minemate.mateforge.interaction.*;
import dev.minemate.mateforge.recipe.CraftingExecutor;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class TaskScheduler {
    private static final AtomicLong IDS = new AtomicLong();
    private static final long MAX_CONTINUOUS_HITCH_NS = 3_000_000_000L;
    private static final long MAX_CUMULATIVE_HITCH_NS = 8_000_000_000L;
    private static final long MAX_PAUSE_ABANDON_NS = 1_800_000_000_000L; // 30m wall-clock cap while paused
    private final ControlTarget bot;
    private final Map<String,MateTask> history = new LinkedHashMap<>();
    private final RequestCache<MateTask> requests = new RequestCache<>();
    private volatile MateTask active;
    private MateTask last;
    private long generation;
    private Skill skill;
    private net.minecraft.server.level.ServerLevel level;
    private NavigationService navigation;
    private long hitchStartNs;
    private long cumulativeHitchNs;
    private long pauseStartNs;

    public TaskScheduler(ControlTarget bot) { this.bot = bot; }
    public MateTask active() { return active; }
    public MateTask last() { return last; }
    public MateTask get(String id) { return id.isBlank() ? (active == null ? last : active) : history.get(id); }
    public List<?> path() { return navigation == null ? List.of() : navigation.path(); }

    public MateTask start(String tool, JsonObject args, String request) {
        var replay = requests.get(request);
        if (replay != null) return replay;
        long next = IDS.incrementAndGet();
        var t = new MateTask(next,tool,args);
        var nav = new NavigationService(bot,t,() -> generation);
        Skill action = switch (tool) {
            case "go_to","follow_player","explore","go_to_surface" -> nav;
            case "mine_block","dig_down" -> new MiningController(bot,t,nav);
            case "craft_item" -> new CraftingExecutor(bot,t,nav);
            case "smelt_item","store_in_chest","take_from_chest" -> new ContainerController(bot,t,nav);
            case "place_block","use_block" -> new BlockInteraction(bot,t,nav);
            case "attack_nearest","eat_or_equip","pickup","sleep" -> new CombatAndNeeds(bot,t,nav);
            default -> throw new IllegalArgumentException("unsupported_tool: "+tool);
        };
        stop("preempted_by_"+tool);
        generation = next;
        navigation = nav;
        skill = action;
        level = bot.player().serverLevel();
        active = t;
        hitchStartNs = 0;
        cumulativeHitchNs = 0;
        pauseStartNs = 0;
        if (bot instanceof TakeoverTarget) ControlFrame.setTaskActive(true);
        history.put(t.id,t);
        requests.put(request,t);
        if (history.size()>128) {
            history.remove(history.keySet().iterator().next());
        }
        MateManager.INSTANCE.events.emit("task_started", Map.of("task_id",t.id,"tool",tool,"args",args));
        return t;
    }

    public void tick() {
        var t = active;
        if (t == null) return;
        if (!bot.active() || !bot.movement().valid()) { stop("control_revoked"); return; }
        if (bot.player().serverLevel()!=level) { stop("dimension_changed"); return; }
        if (!t.token.valid(generation)) { stop(t.token.reason()); return; }
        long now = System.nanoTime();
        // Centralized pause & GUI suspension across ALL skills:
        // - Never consumes active simulation ticks (`t.tickActive()`) while paused or while a GUI screen is open.
        // - Clears navigation's in-flight hitch timer so pause duration NEVER pollutes cumulative hitch budget.
        // - In-reach remote/dedicated-server interactions (no client movement bridge) remain permitted whenever `bot.active() && bot.movement().valid()`.
        // Only allow `use_block` to bypass GUI suspension when a server container menu is ALREADY open (so it immediately reports `menu_busy`).
        boolean containerMenuOpen = bot.player().containerMenu != bot.player().inventoryMenu;
        boolean selfGuiTool = Set.of("use_block", "craft_item", "smelt_item", "store_in_chest", "take_from_chest").contains(t.tool);
        if (bot.movement().paused() || (bot.movement().screenOpen() && !(selfGuiTool && containerMenuOpen))) {
            if (navigation != null) navigation.onSuspended();
            else bot.movement().stop();
            if (pauseStartNs == 0) pauseStartNs = now;
            else if (now - pauseStartNs > MAX_PAUSE_ABANDON_NS) {
                finish("failed", null, "paused_timeout");
            }
            return;
        }
        pauseStartNs = 0;
        try {
            t.tickActive();
            if (!t.tool.equals("follow_player") && t.activeSeconds() > 1200) throw new IllegalStateException("timeout");
            Object result = skill.tick();
            if (!t.token.valid(generation)) stop(t.token.reason());
            else if (result != null) finish("completed",result,null);
        } catch (RuntimeException ex) {
            LogUtils.getLogger().warn("MateForge task {} at {}",t.tool,t.snapshot().get("stage"),ex);
            finish("failed",null,ex.toString());
        }
    }
    public void stop(String reason) {
        if (active == null) return;
        active.token.cancel(reason);
        finish("stopped",null,active.token.reason());
    }

    private void finish(String status,Object result,String error) {
        var t = active;
        active = null;
        generation = -1;
        hitchStartNs = 0;
        cumulativeHitchNs = 0;
        pauseStartNs = 0;
        if (bot instanceof TakeoverTarget) ControlFrame.setTaskActive(false);
        if (navigation != null) {
            try { navigation.onFinish(status, error); }
            catch (RuntimeException ex) { LogUtils.getLogger().warn("Navigation finish diagnostics", ex); }
        }
        try { skill.close(); }
        catch (RuntimeException ex) { LogUtils.getLogger().warn("Task cleanup",ex); }
        navigation = null;
        skill = null;
        level = null;
        if (status.equals("completed")) bot.movement().completed();
        else bot.movement().stop();
        last = t;
        t.finish(status,result,error);
        var fields = new LinkedHashMap<String,Object>();
        fields.put("task_id",t.id);
        fields.put("tool",t.tool);
        if (error != null) fields.put(status.equals("stopped")?"reason":"error",error);
        if (result != null) fields.put("result",result);
        if (t.navigation() != null) fields.put("navigation", t.navigation());
        MateManager.INSTANCE.events.emit(status.equals("completed")?"task_done":"task_"+status,fields);
    }
}
