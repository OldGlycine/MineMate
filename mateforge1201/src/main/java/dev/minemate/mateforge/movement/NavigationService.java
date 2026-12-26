package dev.minemate.mateforge.movement;

import dev.minemate.mateforge.control.ControlFrame;
import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

public final class NavigationService implements Skill {
    private final ServerPlayer p;
    private final MateTask task;
    private final MovementDriver movement;
    private final LongSupplier generation;
    private final Set<BlockPos> blacklist = new HashSet<>();
    private final Deque<BlockPos> route = new ArrayDeque<>();
    private static final long MAX_CONTINUOUS_HITCH_NS = 3_000_000_000L;
    private static final long MAX_CUMULATIVE_HITCH_NS = 8_000_000_000L;
    private BlockPos goal, destination;
    private PathPlanner planner;
    private int stalled, retries;
    private long hitchStartNs, cumulativeHitchNs;
    private long lastSuspensionSeq = ControlFrame.suspensionSeq();
    private double best = Double.MAX_VALUE, radius, bestGoalDistSq = Double.MAX_VALUE;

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
        stalled=0;
        best=Double.MAX_VALUE;
        movement.stop();
    }
    private void retry() {
        if (!route.isEmpty()) blacklist.add(route.peek());
        reset();
        if (++retries>=3) throw new IllegalStateException("path_blocked");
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
            radius=range;
            retries=0;
            bestGoalDistSq=p.blockPosition().distSqr(at);
            blacklist.clear();
        }
        double curGoalDistSq = p.blockPosition().distSqr(at);
        if (curGoalDistSq < bestGoalDistSq - 16.0) {
            // Long-range multi-segment progress: refresh retry budget whenever we advance >= 4 blocks closer!
            bestGoalDistSq = curGoalDistSq;
            retries = 0;
        }
        if (curGoalDistSq<=range*range && (p.onGround() || p.isInWater())) {
            reset();
            return true;
        }
        if (waitingForBridgeRecovery()) return false;
        task.stage("navigate");
        if (route.isEmpty()) {
            if (planner==null) {
                if (!p.onGround() && !p.isInWater()) return false;
                planner=new PathPlanner(p,at,range,blacklist);
            }
            var path = planner.advance();
            if (path==null) return false;
            planner=null;
            if (path.isEmpty()) { retry(); return false; }
            boolean startInWater = p.isInWater() || p.level().getFluidState(p.blockPosition()).is(FluidTags.WATER);
            var smoothed = simplifyPath(p.blockPosition(), List.copyOf(path), cell ->
                !blacklist.contains(cell)
                    && PathPlanner.safe(p, cell)
                    && (startInWater || !p.level().getFluidState(cell).is(FluidTags.WATER))
            );
            route.addAll(smoothed);
        }
        while (!route.isEmpty()) {
            BlockPos next = route.peek();
            if (!PathPlanner.safe(p,next)) { retry(); return false; }
            var center = Vec3.atBottomCenterOf(next);
            double horiz = center.subtract(p.position()).horizontalDistance();
            boolean isFinal = route.size() == 1;
            double passRadius = isFinal ? 0.35 : 0.65;
            if (horiz < passRadius && Math.abs(p.getY() - next.getY()) <= 0.65) {
                route.removeFirst();
                best=Double.MAX_VALUE;
                stalled=0;
                if (route.isEmpty()) {
                    movement.stop();
                    return false;
                }
                // Immediately continue steering toward the next waypoint on the same tick (zero 1-tick brake/jitter!)
                continue;
            }
            double dist = p.position().distanceTo(center);
            if (dist<best-0.035) { stalled=0; best=dist; }
            else if (++stalled>=20) { retry(); return false; }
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
            default -> destination=task.position();
        }
        return reach(destination,range) ? Map.of("reached",true) : null;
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
