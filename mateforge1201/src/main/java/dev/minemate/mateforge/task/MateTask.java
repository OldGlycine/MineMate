package dev.minemate.mateforge.task;

import com.google.gson.JsonObject;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;

public final class MateTask {
    public final String id, tool;
    public final JsonObject args;
    public final CancellationToken token;
    public final CompletableFuture<Void> done = new CompletableFuture<>();
    private final long started = System.nanoTime();
    private final Deque<String> logs = new ArrayDeque<>();
    private long ended;
    private long activeTicks;
    private String status = "running", stage = "starting", error;
    private Object result;
    private final Set<Integer> drops = new HashSet<>();
    private int collected;
    public void trackDrop(int entityId) { drops.add(entityId); }
    public void pickup(int entityId, int count) {
        if (drops.contains(entityId)) collected += count;
    }
    public int collected() { return collected; }
    public double progress;
    public Map<String,Object> target;
    private Map<String,Object> navigation;

    public void navigation(Map<String,Object> diagnostics) {
        this.navigation = diagnostics == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(diagnostics));
    }
    public Map<String,Object> navigation() { return navigation; }

    public MateTask(long generation, String tool, JsonObject args) {
        id = "t_" + generation;
        this.tool = tool;
        this.args = args;
        token = new CancellationToken(generation);
    }

    public String str(String key, String fallback) {
        return args.has(key) ? args.get(key).getAsString().trim() : fallback;
    }
    public int count(int fallback) { return Math.min(64,Math.max(1,Integer.parseInt(str("count",""+fallback)))); }
    public double number(String key, double fallback) {
        double v = Double.parseDouble(str(key,""+fallback));
        if (!Double.isFinite(v)) throw new IllegalArgumentException("invalid_" + key);
        return v;
    }
    public BlockPos position() {
        return BlockPos.containing(number("x",Double.NaN),number("y",Double.NaN),number("z",Double.NaN));
    }
    public void stage(String next) {
        if (!stage.equals(next)) {
            stage = next;
            if (logs.size() == 6) logs.removeFirst();
            logs.add(next);
        }
    }
    public void target(BlockPos at, double fraction) {
        target = at == null ? null : Map.of("x",at.getX(),"y",at.getY(),"z",at.getZ(),"progress",fraction);
    }

    public String status() { return status; }
    public void tickActive() { activeTicks++; }
    public double activeSeconds() { return activeTicks / 20.0; }
    public double elapsed() { return ((ended == 0 ? System.nanoTime() : ended)-started)/1000000/1000.0; }
    void finish(String status, Object result, String error) {
        this.status = status;
        this.result = result;
        this.error = error;
        this.ended = System.nanoTime();
        if (status.equals("completed")) progress = 1;
        done.complete(null);
    }
    public Map<String,Object> snapshot() {
        var data = new LinkedHashMap<String,Object>();
        data.put("task_id",id);
        data.put("tool",tool);
        data.put("args",args);
        data.put("status",status);
        data.put("stage",stage);
        data.put("progress",progress);
        data.put("elapsed_s",elapsed());
        data.put("result",result);
        data.put("error",error);
        if (navigation != null) data.put("navigation",navigation);
        data.put("logs",List.copyOf(logs));
        return data;
    }
}
