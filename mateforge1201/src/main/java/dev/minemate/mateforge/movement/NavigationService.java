package dev.minemate.mateforge.movement;

import dev.minemate.mateforge.control.ControlFrame;
import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

public final class NavigationService implements Skill {
    public enum PreflightOutcome { ADMISSIBLE, NO_ADMISSIBLE_ENDPOINT, UNKNOWN_UNLOADED_OR_LARGE }

    private final ServerPlayer p;
    private final MateTask task;
    private final MovementDriver movement;
    private final LongSupplier generation;
    private final Set<BlockPos> blacklist = new HashSet<>();
    private final Set<BlockPos> visitedSegmentEnds = new HashSet<>();
    private final Deque<BlockPos> route = new ArrayDeque<>();
    private static final long MAX_CONTINUOUS_HITCH_NS = 3_000_000_000L;
    private static final long MAX_CUMULATIVE_HITCH_NS = 8_000_000_000L;
    private static final int MAX_PREFLIGHT_RADIUS = 3;
    private static final long MAX_PREFLIGHT_SLICE_NS = 350_000L;
    private static final int MAX_TASK_PLAN_TICKS = 160; // ~8s cumulative planning across finite tasks
    private BlockPos goal, destination, requestedGoal, startPos, suggestedSurface, lastFailedWaypoint, activeSegmentEnd;
    private String goalMode = "exact";
    private boolean snapped;
    private int snapDeltaY;
    private PathPlanner planner;
    private PathPlanner.PlanResult lastPlanResult;
    private int stalled, movementRetries, planId, segmentCount, replanCount, taskPlanTicks, moveDiagTicks;
    private boolean preflightDone;
    private long hitchStartNs, cumulativeHitchNs;
    private long lastSuspensionSeq = ControlFrame.suspensionSeq();
    private double best = Double.MAX_VALUE, radius, bestGoalDist = Double.MAX_VALUE;

    public NavigationService(ControlTarget bot,MateTask task,LongSupplier generation) {
        this.p=bot.player();
        this.task=task;
        this.movement=bot.movement();
        this.generation=generation;
    }
    public List<?> path() {
        return route.stream().map(v -> Map.of("x",v.getX(),"y",v.getY(),"z",v.getZ())).toList();
    }
    public void reset() {
        route.clear();
        planner=null;
        activeSegmentEnd=null;
        stalled=0;
        moveDiagTicks=0;
        best=Double.MAX_VALUE;
        movement.stop();
    }

    @Override
    public void close() {
        reset();
    }

    /** Called centrally by TaskScheduler with the true terminal outcome so live position is refreshed without clobbering failure reasons. */
    public void onFinish(String status, String error) {
        if (goal == null) return;
        if ("stopped".equals(status)) {
            String reason = (error == null || error.isBlank()) ? "stopped" : error;
            recordDiagnostics("stopped", reason, lastPlanResult, null);
        } else if (task.navigation() != null) {
            var updated = new LinkedHashMap<String, Object>(task.navigation());
            BlockPos cur = p.blockPosition();
            updated.put("current_position", posMap(cur));
            updated.put("remaining_distance", Math.round(Math.sqrt(cur.distSqr(goal)) * 100.0) / 100.0);
            task.navigation(updated);
        }
    }

    /** Retry ONLY after an actual in-flight movement stall or invalidated route waypoint (never on unchanged planner exhaustion). */
    private void retryMovement(BlockPos failedWaypoint, String cause) {
        if (failedWaypoint != null) {
            blacklist.add(failedWaypoint);
            lastFailedWaypoint = failedWaypoint;
        }
        reset();
        replanCount++;
        if (++movementRetries >= 3) {
            recordDiagnostics("failed", cause, null, "Movement stalled repeatedly on path waypoints.");
            throw new NavigationException(cause, false);
        }
        recordDiagnostics("replanning", cause, null, null);
    }

    /** Clear any in-flight hitch timer when scheduler suspends on pause or GUI so paused time never pollutes cumulativeHitchNs. */
    public void onSuspended() {
        movement.stop();
        hitchStartNs = 0;
        lastSuspensionSeq = ControlFrame.suspensionSeq();
    }
    /** Centralized wall-clock hitch & GUI suspension check for all movement-dependent callers. */
    public boolean waitingForBridgeRecovery() {
        if (!movement.valid()) {
            movement.requireMovement();
        }
        long curSusp = ControlFrame.suspensionSeq();
        if (curSusp != lastSuspensionSeq) {
            // A pause or GUI suspension occurred since the previous tick (even with 0 intervening server ticks!).
            lastSuspensionSeq = curSusp;
            hitchStartNs = 0;
        }
        if (movement.paused() || movement.screenOpen()) {
            // Pause locomotion cleanly while singleplayer is paused or a GUI is open (never consume stall/retry budget!)
            movement.stop();
            hitchStartNs = 0;
            return true;
        }
        long now = System.nanoTime();
        if (!movement.available()) {
            movement.stop();
            if (hitchStartNs == 0) hitchStartNs = now;
            long continuous = now - hitchStartNs;
            if (continuous > MAX_CONTINUOUS_HITCH_NS || cumulativeHitchNs + continuous > MAX_CUMULATIVE_HITCH_NS) {
                movement.requireMovement();
            }
            return true;
        }
        if (hitchStartNs != 0) {
            cumulativeHitchNs += Math.max(0L, now - hitchStartNs);
            hitchStartNs = 0;
        }
        return false;
    }
    public boolean reachBlock(BlockPos at,double range) {
        if (!movement.available() && p.canReach(at,0)) return true;
        return reach(at,range);
    }

    /**
     * Bounded exact-sphere preflight check: determines if ANY admissible feet position exists within
     * Euclidean radius {@code range} of {@code goal}. Never reports NO_ADMISSIBLE_ENDPOINT if any chunk
     * in the region is unloaded or if the sphere exceeds the bounded preflight radius.
     */
    static PreflightOutcome preflightAcceptanceRegion(
        BlockPos goal,
        double range,
        Predicate<BlockPos> isLoaded,
        Predicate<BlockPos> isAdmissible
    ) {
        return preflightAcceptanceRegion(goal, range, isLoaded, isAdmissible, Long.MAX_VALUE);
    }

    static PreflightOutcome preflightAcceptanceRegion(
        BlockPos goal,
        double range,
        Predicate<BlockPos> isLoaded,
        Predicate<BlockPos> isAdmissible,
        long deadlineNs
    ) {
        if (range < 0 || range > MAX_PREFLIGHT_RADIUS) return PreflightOutcome.UNKNOWN_UNLOADED_OR_LARGE;
        int r = (int) Math.ceil(range);
        double rSq = range * range;
        boolean sawUnloaded = false;
        // Check center first for fast-path success.
        if (!isLoaded.test(goal)) {
            sawUnloaded = true;
        } else if (isAdmissible.test(goal)) {
            return PreflightOutcome.ADMISSIBLE;
        }
        int checked = 0;
        for (int dy = 0; Math.abs(dy) <= r; dy = dy <= 0 ? -dy + 1 : -dy) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (dx * dx + dy * dy + dz * dz > rSq) continue;
                    if ((++checked & 15) == 0 && System.nanoTime() >= deadlineNs) {
                        return PreflightOutcome.UNKNOWN_UNLOADED_OR_LARGE;
                    }
                    BlockPos cand = goal.offset(dx, dy, dz);
                    if (!isLoaded.test(cand)) {
                        sawUnloaded = true;
                        continue;
                    }
                    if (isAdmissible.test(cand)) {
                        return PreflightOutcome.ADMISSIBLE;
                    }
                }
            }
        }
        return sawUnloaded ? PreflightOutcome.UNKNOWN_UNLOADED_OR_LARGE : PreflightOutcome.NO_ADMISSIBLE_ENDPOINT;
    }

    /**
     * Bounded downward surface projection through clear non-obstructed vertical space only.
     * Never tunnels through solid roofs/floors, stops at unloaded chunks or obstructions, and preserves X/Z.
     */
    static BlockPos projectDownSurface(
        BlockPos requested,
        int maxSnapDown,
        Predicate<BlockPos> isLoaded,
        Predicate<BlockPos> isClearToDescend,
        Predicate<BlockPos> isAdmissible
    ) {
        int limit = Math.max(0, Math.min(32, maxSnapDown));
        for (int dy = 0; dy <= limit; dy++) {
            BlockPos cand = requested.below(dy);
            if (!isLoaded.test(cand)) return null;
            if (isAdmissible.test(cand)) return cand;
            // Stop immediately if we hit an obstruction (solid roof/floor/dangerous block) so we never tunnel across floors!
            if (!isClearToDescend.test(cand)) return null;
        }
        return null;
    }

    private boolean isClearToDescend(BlockPos pos) {
        var level = p.level();
        if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos) || PathPlanner.dangerous(p, pos)) return false;
        var state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) {
            // Do not blindly descend through lava or deep underwater shafts; water surface itself is admissible via safe().
            return false;
        }
        return state.getCollisionShape(level, pos, CollisionContext.of(p)).isEmpty();
    }

    private static Map<String, Object> posMap(BlockPos pos) {
        return pos == null ? null : Map.of("x", pos.getX(), "y", pos.getY(), "z", pos.getZ());
    }

    private void recordDiagnostics(String phase, String reasonCode, PathPlanner.PlanResult res, String hint) {
        var d = new LinkedHashMap<String, Object>();
        d.put("phase", phase);
        d.put("reason_code", reasonCode);
        d.put("goal_mode", goalMode);
        if (requestedGoal != null) d.put("requested_goal", posMap(requestedGoal));
        if (goal != null) d.put("resolved_goal", posMap(goal));
        d.put("radius", radius);
        if (snapped) {
            d.put("snapped", true);
            d.put("snap_delta_y", snapDeltaY);
        }
        if (startPos != null) d.put("start_position", posMap(startPos));
        BlockPos cur = p.blockPosition();
        d.put("current_position", posMap(cur));
        if (goal != null) {
            d.put("remaining_distance", Math.round(Math.sqrt(cur.distSqr(goal)) * 100.0) / 100.0);
        }
        d.put("plan_id", planId);
        d.put("segment_count", segmentCount);
        d.put("replan_count", replanCount);
        d.put("task_plan_ticks", taskPlanTicks);
        if (res != null) {
            d.put("discovered_nodes", res.discoveredNodes());
            d.put("expanded_nodes", res.expandedNodes());
            d.put("open_size", res.openSize());
            d.put("plan_ticks", res.planTicks());
            if (res.bestPartial() != null) d.put("partial_endpoint", posMap(res.bestPartial()));
            if (res.hitUnloadedBoundary()) d.put("hit_unloaded_boundary", true);
        } else if (planner != null) {
            d.put("discovered_nodes", planner.discoveredNodes());
            d.put("expanded_nodes", planner.expandedNodes());
            d.put("open_size", planner.openSize());
            d.put("plan_ticks", planner.planTicks());
            if (planner.bestPartial() != null) d.put("partial_endpoint", posMap(planner.bestPartial()));
        }
        if (suggestedSurface != null) d.put("suggested_surface", posMap(suggestedSurface));
        if (lastFailedWaypoint != null) d.put("last_failed_waypoint", posMap(lastFailedWaypoint));
        if (hint != null && !hint.isBlank()) d.put("hint", hint);
        task.navigation(d);
    }

    /** Corner-safe string-pulling that collapses 4-way Manhattan staircases into straight lines without clipping walls or pits. */
    static List<BlockPos> simplifyPath(BlockPos start, List<BlockPos> raw, Predicate<BlockPos> isWalkable) {
        if (raw.size() <= 1) return raw;
        List<BlockPos> out = new ArrayList<>();
        BlockPos anchor = start;
        int i = 0;
        while (i < raw.size()) {
            int bestIdx = i;
            if (raw.get(i).getY() == anchor.getY()) {
                int maxLook = Math.min(raw.size() - 1, i + 12);
                for (int j = maxLook; j > i; j--) {
                    BlockPos cand = raw.get(j);
                    if (cand.getY() != anchor.getY()) continue;
                    // Only shortcut across a flat run (no intermediate elevation jumps/drops hidden between i..j)
                    boolean allSameY = true;
                    for (int k = i; k <= j; k++) {
                        if (raw.get(k).getY() != anchor.getY()) { allSameY = false; break; }
                    }
                    if (allSameY && clearCorridor(anchor, cand, isWalkable)) {
                        bestIdx = j;
                        break;
                    }
                }
            }
            BlockPos chosen = raw.get(bestIdx);
            out.add(chosen);
            anchor = chosen;
            i = bestIdx + 1;
        }
        return out;
    }

    private static boolean clearCorridor(BlockPos a, BlockPos b, Predicate<BlockPos> isWalkable) {
        if (a.getY() != b.getY()) return false;
        double ax = a.getX() + 0.5, az = a.getZ() + 0.5;
        double bx = b.getX() + 0.5, bz = b.getZ() + 0.5;
        double dist = Math.hypot(bx - ax, bz - az);
        int steps = Math.max(2, (int) Math.ceil(dist * 4.0));
        int y = a.getY();
        double halfWidth = 0.35;
        for (int s = 1; s <= steps; s++) {
            double t = s / (double) steps;
            double sx = ax + (bx - ax) * t;
            double sz = az + (bz - az) * t;
            int minX = (int) Math.floor(sx - halfWidth);
            int maxX = (int) Math.floor(sx + halfWidth);
            int minZ = (int) Math.floor(sz - halfWidth);
            int maxZ = (int) Math.floor(sz + halfWidth);
            for (int cx = minX; cx <= maxX; cx++) {
                for (int cz = minZ; cz <= maxZ; cz++) {
                    if (!isWalkable.test(new BlockPos(cx, y, cz))) return false;
                }
            }
        }
        return true;
    }

    public boolean reach(BlockPos at,double range) {
        if (!task.token.valid(generation.getAsLong())) return false;
        if (!at.equals(goal) || range!=radius) {
            reset();
            goal=at;
            if (!snapped || !"go_to".equals(task.tool)) {
                requestedGoal = at;
            }
            startPos = p.blockPosition();
            radius=range;
            movementRetries=0;
            preflightDone=false;
            suggestedSurface=null;
            lastFailedWaypoint=null;
            lastPlanResult=null;
            visitedSegmentEnds.clear();
            bestGoalDist=Math.sqrt(p.blockPosition().distSqr(at));
            blacklist.clear();
        }
        double curGoalDistSq = p.blockPosition().distSqr(at);
        double curGoalDist = Math.sqrt(curGoalDistSq);
        if (curGoalDist < bestGoalDist - 4.0) {
            // Long-range multi-segment progress: refresh movement retry budget whenever we advance >= 4 blocks closer!
            bestGoalDist = curGoalDist;
            movementRetries = 0;
            if ("follow_player".equals(task.tool)) {
                taskPlanTicks = 0;
            }
        }
        if (curGoalDistSq<=range*range && (p.onGround() || p.isInWater())) {
            reset();
            if ("follow_player".equals(task.tool)) {
                taskPlanTicks = 0;
            }
            recordDiagnostics("reached", "ok", lastPlanResult, null);
            return true;
        }
        if (waitingForBridgeRecovery()) return false;
        if (route.isEmpty()) {
            if (!preflightDone) {
                preflightDone = true;
                var outcome = preflightAcceptanceRegion(
                    at,
                    range,
                    pos -> p.level().hasChunkAt(pos),
                    pos -> !blacklist.contains(pos) && PathPlanner.safe(p, pos),
                    System.nanoTime() + MAX_PREFLIGHT_SLICE_NS
                );
                if (outcome == PreflightOutcome.NO_ADMISSIBLE_ENDPOINT) {
                    suggestedSurface = projectDownSurface(
                        at,
                        24,
                        pos -> p.level().hasChunkAt(pos),
                        this::isClearToDescend,
                        pos -> PathPlanner.safe(p, pos)
                    );
                    String hint = suggestedSurface != null
                        ? "No walkable position within range " + range + " of (" + at.getX() + "," + at.getY() + "," + at.getZ()
                            + "); ground directly below is at (" + suggestedSurface.getX() + "," + suggestedSurface.getY() + "," + suggestedSurface.getZ()
                            + "). Retry with that y or pass goal_mode='project_down'."
                        : "No walkable position exists within range " + range + " of (" + at.getX() + "," + at.getY() + "," + at.getZ()
                            + ") (target may be mid-air over a deep drop or inside solid blocks).";
                    recordDiagnostics("preflight_failed", "no_admissible_endpoint", null, hint);
                    throw new NavigationException("no_admissible_endpoint", false);
                }
            }
            task.stage("planning");
            if (planner==null) {
                if (!p.onGround() && !p.isInWater()) return false;
                planId++;
                planner=new PathPlanner(p,at,range,blacklist);
                recordDiagnostics("planning", "searching", null, null);
            }
            if (++taskPlanTicks > MAX_TASK_PLAN_TICKS) {
                recordDiagnostics("planning_exhausted", "task_planning_budget", lastPlanResult,
                    "Cumulative planning budget exceeded for this task.");
                planner = null;
                throw new NavigationException("task_planning_budget", true);
            }
            var res = planner.advanceDetailed();
            lastPlanResult = res;
            if (res.status() == PathPlanner.PlanStatus.PENDING) {
                if (res.planTicks() % 5 == 0) {
                    recordDiagnostics("planning", "searching", res, null);
                }
                return false;
            }
            planner=null;
            if (res.status() == PathPlanner.PlanStatus.EXHAUSTED) {
                if (suggestedSurface == null) {
                    suggestedSurface = projectDownSurface(
                        at,
                        24,
                        pos -> p.level().hasChunkAt(pos),
                        this::isClearToDescend,
                        pos -> PathPlanner.safe(p, pos)
                    );
                }
                String reason = res.reasonCode();
                boolean fatalBudget = res.reason() == PathPlanner.ExhaustReason.PLANNING_BUDGET;
                String hint = switch (res.reason()) {
                    case NODE_LIMIT, PLANNING_BUDGET -> res.bestPartial() != null
                        ? "Search budget reached before connecting to goal; closest explored reachable cell is ("
                            + res.bestPartial().getX() + "," + res.bestPartial().getY() + "," + res.bestPartial().getZ() + ")."
                        : "Search budget reached before finding a path to goal.";
                    case UNLOADED_BOUNDARY -> "Path search reached unloaded chunk boundary.";
                    default -> res.bestPartial() != null
                        ? "No walkable path found within local search domain; closest reachable cell is ("
                            + res.bestPartial().getX() + "," + res.bestPartial().getY() + "," + res.bestPartial().getZ() + ")."
                        : "No walkable path found within local search domain (cliff drop >3 blocks or enclosed barrier).";
                };
                recordDiagnostics("planning_exhausted", reason, res, hint);
                throw new NavigationException(reason, fatalBudget);
            }
            var path = res.path();
            if (path == null || path.isEmpty()) {
                // Already satisfied at start cell
                recordDiagnostics("reached", "ok", res, null);
                return p.onGround() || p.isInWater();
            }
            if (res.status() == PathPlanner.PlanStatus.SEGMENT_PATH) {
                segmentCount++;
                BlockPos segEnd = path.getLast();
                if (visitedSegmentEnds.contains(segEnd)) {
                    recordDiagnostics("planning_exhausted", "segment_cycle", res,
                        "Repeated intermediate segment endpoint detected without making net progress.");
                    throw new NavigationException("segment_cycle", false);
                }
                activeSegmentEnd = segEnd;
            } else {
                activeSegmentEnd = null;
            }
            boolean startInWater = p.isInWater() || p.level().getFluidState(p.blockPosition()).is(FluidTags.WATER);
            var smoothed = simplifyPath(p.blockPosition(), List.copyOf(path), cell ->
                !blacklist.contains(cell)
                    && PathPlanner.safe(p, cell)
                    && (startInWater || !p.level().getFluidState(cell).is(FluidTags.WATER))
            );
            route.addAll(smoothed);
            if ("follow_player".equals(task.tool)) {
                taskPlanTicks = 0;
            }
            moveDiagTicks = 0;
            task.stage("moving");
            recordDiagnostics("moving", "ok", res, null);
        }
        while (!route.isEmpty()) {
            BlockPos next = route.peek();
            if (!PathPlanner.safe(p,next)) { retryMovement(next, "waypoint_invalidated"); return false; }
            var center = Vec3.atBottomCenterOf(next);
            double horiz = center.subtract(p.position()).horizontalDistance();
            boolean isFinal = route.size() == 1;
            double passRadius = isFinal ? 0.35 : 0.65;
            if (horiz < passRadius && Math.abs(p.getY() - next.getY()) <= 0.65) {
                route.removeFirst();
                best=Double.MAX_VALUE;
                stalled=0;
                if (route.isEmpty()) {
                    if (activeSegmentEnd != null) {
                        visitedSegmentEnds.add(activeSegmentEnd);
                        activeSegmentEnd = null;
                    }
                    movement.stop();
                    recordDiagnostics("moving", "segment_reached", lastPlanResult, null);
                    return false;
                }
                recordDiagnostics("moving", "ok", lastPlanResult, null);
                // Immediately continue steering toward the next waypoint on the same tick (zero 1-tick brake/jitter!)
                continue;
            }
            double dist = p.position().distanceTo(center);
            if (dist<best-0.035) { stalled=0; best=dist; }
            else if (++stalled>=20) { retryMovement(next, "movement_stalled"); return false; }
            if (++moveDiagTicks >= 10) {
                moveDiagTicks = 0;
                recordDiagnostics("moving", "ok", lastPlanResult, null);
            }
            movement.step(next, stalled==10, isFinal);
            return false;
        }
        return false;
    }

    public Object tick() {
        if (waitingForBridgeRecovery()) return null;
        double range = Math.max(0,task.number("range",task.number("distance",2)));
        switch (task.tool) {
            case "follow_player" -> {
                var other=p.server.getPlayerList().getPlayerByName(task.str("player",task.str("username","")));
                if (other==null || other.level()!=p.level() || other==p) throw new IllegalArgumentException("player_not_found");
                if (destination==null || destination.distSqr(other.blockPosition())>=4 || route.isEmpty() && planner==null)
                    destination=other.blockPosition();
                reach(destination,Math.max(1,task.number("distance",3)));
                double seconds=task.number("seconds",-1);
                return seconds>0 && task.activeSeconds()>=seconds ? Map.of("followed",other.getName().getString()) : null;
            }
            case "explore" -> {
                if (destination==null) {
                    int dist = (int)Math.max(8,Math.min(96,task.number("distance",36)));
                    destination = pickExploreDestination(dist, task.str("direction",""));
                }
                range=4;
            }
            case "go_to_surface" -> {
                if (destination==null) destination=p.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,p.blockPosition());
                if (p.level().canSeeSky(p.blockPosition())) return Map.of("surface",true);
                range=0;
            }
            default -> {
                if (destination == null) {
                    requestedGoal = task.position();
                    String mode = task.str("goal_mode", "exact").trim().toLowerCase(Locale.ROOT);
                    if (!mode.equals("exact") && !mode.equals("project_down")) {
                        throw new IllegalArgumentException("invalid_goal_mode:" + mode);
                    }
                    goalMode = mode;
                    if ("project_down".equals(goalMode)) {
                        int maxSnap = (int) Math.max(1, Math.min(32, task.number("max_snap_down", 16)));
                        BlockPos resolved = projectDownSurface(
                            requestedGoal,
                            maxSnap,
                            pos -> p.level().hasChunkAt(pos),
                            this::isClearToDescend,
                            pos -> PathPlanner.safe(p, pos)
                        );
                        if (resolved != null && !resolved.equals(requestedGoal)) {
                            destination = resolved;
                            snapped = true;
                            snapDeltaY = requestedGoal.getY() - resolved.getY();
                        } else {
                            destination = requestedGoal;
                        }
                    } else {
                        destination = requestedGoal;
                    }
                }
            }
        }
        if (!reach(destination, range)) return null;
        var out = new LinkedHashMap<String, Object>();
        out.put("reached", true);
        out.put("resolved_goal", posMap(destination));
        if (snapped) {
            out.put("snapped", true);
            out.put("snap_delta_y", snapDeltaY);
        }
        return out;
    }

    /** Pick a loaded, surface-snapped walkable exploration waypoint along requested or facing direction. */
    private BlockPos pickExploreDestination(int dist, String dirStr) {
        double baseAngle;
        String d = dirStr == null ? "" : dirStr.trim().toLowerCase(Locale.ROOT);
        switch (d) {
            case "north","n" -> baseAngle = -Math.PI / 2.0;
            case "south","s" -> baseAngle = Math.PI / 2.0;
            case "east","e" -> baseAngle = 0.0;
            case "west","w" -> baseAngle = Math.PI;
            case "ne","northeast" -> baseAngle = -Math.PI / 4.0;
            case "nw","northwest" -> baseAngle = -3.0 * Math.PI / 4.0;
            case "se","southeast" -> baseAngle = Math.PI / 4.0;
            case "sw","southwest" -> baseAngle = 3.0 * Math.PI / 4.0;
            default -> {
                var f = p.getDirection();
                baseAngle = Math.atan2(f.getStepZ(), f.getStepX());
            }
        }
        var origin = p.blockPosition();
        var level = p.level();
        double[] angleOffsets = {0.0, 0.35, -0.35, 0.75, -0.75, Math.PI / 2.0, -Math.PI / 2.0};
        for (double off : angleOffsets) {
            double ang = baseAngle + off;
            double ux = Math.cos(ang);
            double uz = Math.sin(ang);
            for (int r = dist; r >= Math.max(8, dist / 2); r -= 6) {
                int tx = origin.getX() + (int)Math.round(ux * r);
                int tz = origin.getZ() + (int)Math.round(uz * r);
                if (!level.hasChunkAt(new BlockPos(tx, origin.getY(), tz))) continue;
                var surf = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(tx, origin.getY(), tz));
                if (PathPlanner.safe(p, surf) && level.getFluidState(surf).isEmpty()) {
                    return surf;
                }
            }
        }
        // Fallback: surface-snapped point even if slightly closer/water
        int fx = origin.getX() + (int)Math.round(Math.cos(baseAngle) * Math.min(dist, 24));
        int fz = origin.getZ() + (int)Math.round(Math.sin(baseAngle) * Math.min(dist, 24));
        BlockPos fb = new BlockPos(fx, origin.getY(), fz);
        return level.hasChunkAt(fb) ? level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, fb) : fb;
    }
}
