package dev.minemate.mateforge.movement;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Incremental A*. A node is the block containing the player's feet. */
public final class PathPlanner {
    public enum PlanStatus { PENDING, GOAL_PATH, SEGMENT_PATH, EXHAUSTED }
    public enum ExhaustReason { NONE, NO_PATH_IN_DOMAIN, NODE_LIMIT, PLANNING_BUDGET, UNLOADED_BOUNDARY }

    public record PlanResult(
        PlanStatus status,
        Deque<BlockPos> path,
        ExhaustReason reason,
        int discoveredNodes,
        int expandedNodes,
        int openSize,
        int planTicks,
        BlockPos bestPartial,
        Deque<BlockPos> partialPath,
        boolean hitUnloadedBoundary
    ) {
        public String reasonCode() {
            return switch (reason) {
                case NONE -> "ok";
                case NO_PATH_IN_DOMAIN -> "no_path_in_search_domain";
                case NODE_LIMIT -> "node_limit";
                case PLANNING_BUDGET -> "planning_budget";
                case UNLOADED_BOUNDARY -> "unloaded_boundary";
            };
        }
    }

    static final long DEFAULT_SLICE_NS = 750_000L;
    static final int DEFAULT_MAX_EXPANDED = 1500;
    static final int DEFAULT_MAX_DISCOVERED = 4096;
    static final int DEFAULT_MAX_PLAN_TICKS = 45;

    private record Node(BlockPos at,Node parent,double cost,double score) {}
    private static final int[] HEIGHTS = {0,1,-1,-2,-3};
    private static final int[] DIAG_HEIGHTS = {0,1,-1};
    private static final int[][] DIAGS = {{1,1},{1,-1},{-1,1},{-1,-1}};
    private static final Direction[] SIDES = {Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
    private final Map<BlockPos,Double> costs = new HashMap<>();
    private final Set<BlockPos> excluded;
    private final BlockPos start, goal;
    private final BiPredicate<BlockPos,BlockPos> traversable;
    private final java.util.function.ToDoubleFunction<BlockPos> stepPenalty;
    private final Predicate<BlockPos> isLoaded;
    private final boolean allowDiagonal;
    private final double range;
    private final int maxExpandedNodes;
    private final int maxDiscoveredNodes;
    private final int maxPlanTicks;
    private Node current;
    private Node bestNode;
    private double bestNodeDistSq;
    private int edge;
    private int expandedNodes;
    private int planTicks;
    private boolean hitUnloadedBoundary;

    PathPlanner(ServerPlayer player,BlockPos goal,double range,Set<BlockPos> excluded) {
        this(player.blockPosition(),goal,range,excluded,(from,to) -> {
            int dx = to.getX() - from.getX();
            int dz = to.getZ() - from.getZ();
            if (dx == 0 && dz == 0) {
                return player.level().hasChunkAt(from) && player.level().getFluidState(from).is(FluidTags.WATER)
                    && safe(player,to) && edgeClear(player,from,to);
            }
            if (!safe(player,to) || !edgeClear(player,from,to)) return false;
            if (dx != 0 && dz != 0) {
                // Strict corner clearance: both cardinal flank cells at the higher of (from.y, to.y) must be clear and non-dangerous!
                int checkY = Math.max(from.getY(), to.getY());
                BlockPos flankA = new BlockPos(from.getX() + dx, checkY, from.getZ());
                BlockPos flankB = new BlockPos(from.getX(), checkY, from.getZ() + dz);
                return cornerOpen(player, flankA) && cornerOpen(player, flankB)
                    && !dangerous(player, flankA.below()) && !dangerous(player, flankB.below());
            }
            return true;
        }, at -> {
            boolean startWater = player.isInWater() || player.level().getFluidState(player.blockPosition()).is(FluidTags.WATER);
            return !startWater && player.level().hasChunkAt(at) && player.level().getFluidState(at).is(FluidTags.WATER) ? 2.2 : 0.0;
        }, at -> player.level().hasChunkAt(at), true, DEFAULT_MAX_EXPANDED, DEFAULT_MAX_DISCOVERED, DEFAULT_MAX_PLAN_TICKS);
    }
    PathPlanner(BlockPos start,BlockPos goal,double range,Set<BlockPos> excluded,
                BiPredicate<BlockPos,BlockPos> traversable) {
        this(start,goal,range,excluded,traversable,at -> 0.0,at -> true,false,
            DEFAULT_MAX_EXPANDED,DEFAULT_MAX_DISCOVERED,0);
    }
    PathPlanner(BlockPos start,BlockPos goal,double range,Set<BlockPos> excluded,
                BiPredicate<BlockPos,BlockPos> traversable,
                java.util.function.ToDoubleFunction<BlockPos> stepPenalty,
                boolean allowDiagonal) {
        this(start,goal,range,excluded,traversable,stepPenalty,at -> true,allowDiagonal,
            DEFAULT_MAX_EXPANDED,DEFAULT_MAX_DISCOVERED,0);
    }
    PathPlanner(BlockPos start,BlockPos goal,double range,Set<BlockPos> excluded,
                BiPredicate<BlockPos,BlockPos> traversable,
                java.util.function.ToDoubleFunction<BlockPos> stepPenalty,
                Predicate<BlockPos> isLoaded,
                boolean allowDiagonal,
                int maxExpandedNodes,
                int maxDiscoveredNodes,
                int maxPlanTicks) {
        this.start = start;
        this.traversable = traversable;
        this.stepPenalty = stepPenalty;
        this.isLoaded = isLoaded;
        this.allowDiagonal = allowDiagonal;
        this.goal = goal;
        this.range = range;
        this.excluded = excluded;
        this.maxExpandedNodes = Math.max(1, maxExpandedNodes);
        this.maxDiscoveredNodes = Math.max(1, maxDiscoveredNodes);
        this.maxPlanTicks = Math.max(0, maxPlanTicks);
        this.bestNodeDistSq = start.distSqr(goal);
        open.add(new Node(start,null,0,Math.sqrt(bestNodeDistSq)));
        costs.put(start,0d);
    }
    private static boolean cornerOpen(ServerPlayer p, BlockPos at) {
        var level = p.level();
        if (!level.hasChunkAt(at) || dangerous(p, at) || dangerous(p, at.above())) return false;
        var body = p.getDimensions(p.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(at));
        return level.noCollision(p, body);
    }
    public static boolean dangerous(ServerPlayer p, BlockPos at) {
        var level = p.level();
        if (!level.hasChunkAt(at) || level.isOutsideBuildHeight(at)) return true;
        var state = level.getBlockState(at);
        return state.getFluidState().is(FluidTags.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
            || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW)
            || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SWEET_BERRY_BUSH);
    }
    public static boolean safe(ServerPlayer p, BlockPos at) {
        var level = p.level();
        if (!level.getWorldBorder().isWithinBounds(at) || dangerous(p,at) || dangerous(p,at.above())
            || dangerous(p,at.below())) return false;
        var context = CollisionContext.of(p);
        var floor = level.getBlockState(at.below()).getCollisionShape(level,at.below(),context);
        var shape = level.getBlockState(at).getCollisionShape(level,at,context);
        double step = shape.isEmpty()?0:shape.max(Direction.Axis.Y);
        if (step>=1 || step>0.2 && dangerous(p,at.above(2))) return false;
        var body = p.getDimensions(p.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(at).add(0,step,0));
        if (!level.noCollision(p,body)) return false;
        if (level.getFluidState(at).is(FluidTags.WATER)) return true;
        return (step>0 || !floor.isEmpty()) && !level.noCollision(p,body.move(0,-0.06,0));
    }
    private static boolean edgeClear(ServerPlayer p,BlockPos from,BlockPos to) {
        int dy = to.getY()-from.getY();
        if (dy>0 && (!p.level().noCollision(p,p.getDimensions(p.getPose()).makeBoundingBox(
                Vec3.atBottomCenterOf(from.above()))) || dangerous(p,from.above(2)))) return false;
        for (int h=2;h<=1-dy;h++) {
            var at = to.above(h);
            if (dangerous(p,at) || !p.level().getBlockState(at).getCollisionShape(p.level(),at,CollisionContext.of(p)).isEmpty()) return false;
        }
        return true;
    }

    private static Deque<BlockPos> reconstruct(Node end) {
        Deque<BlockPos> path = new ArrayDeque<>();
        for (Node n = end; n != null && n.parent != null; n = n.parent) path.addFirst(n.at);
        return path;
    }

    private PlanResult makeResult(PlanStatus status, Deque<BlockPos> path, ExhaustReason reason) {
        BlockPos partialPos = bestNode == null ? null : bestNode.at;
        Deque<BlockPos> partialPath = (status == PlanStatus.EXHAUSTED && bestNode != null) ? reconstruct(bestNode) : null;
        return new PlanResult(
            status,
            path,
            reason,
            costs.size(),
            expandedNodes,
            open.size(),
            planTicks,
            partialPos,
            partialPath,
            hitUnloadedBoundary
        );
    }

    // Legacy wrapper: null means pending, empty means exhausted, non-empty means path.
    Deque<BlockPos> advance() { return advance(System.nanoTime() + DEFAULT_SLICE_NS); }

    Deque<BlockPos> advance(long deadline) {
        PlanResult r = advanceDetailed(deadline);
        if (r.status() == PlanStatus.PENDING) return null;
        if (r.status() == PlanStatus.EXHAUSTED) return new ArrayDeque<>();
        return r.path();
    }

    PlanResult advanceDetailed() { return advanceDetailed(System.nanoTime() + DEFAULT_SLICE_NS); }

    PlanResult advanceDetailed(long deadline) {
        planTicks++;
        do {
            if (current==null) {
                while (true) {
                    current = open.poll();
                    if (current == null) {
                        return makeResult(
                            PlanStatus.EXHAUSTED,
                            new ArrayDeque<>(),
                            hitUnloadedBoundary ? ExhaustReason.UNLOADED_BOUNDARY : ExhaustReason.NO_PATH_IN_DOMAIN
                        );
                    }
                    Double bestCost = costs.get(current.at);
                    if (bestCost != null && current.cost <= bestCost) break;
                }
                expandedNodes++;
                double dSq = current.at.distSqr(goal);
                if (current.parent != null && dSq < bestNodeDistSq) {
                    bestNodeDistSq = dSq;
                    bestNode = current;
                }
                if (dSq <= range * range) {
                    return makeResult(PlanStatus.GOAL_PATH, reconstruct(current), ExhaustReason.NONE);
                }
                if (start.distSqr(goal) > 24*24 && start.distSqr(current.at) >= 22*22
                    && dSq < start.distSqr(goal)) {
                    return makeResult(PlanStatus.SEGMENT_PATH, reconstruct(current), ExhaustReason.NONE);
                }
                if (expandedNodes >= maxExpandedNodes || costs.size() >= maxDiscoveredNodes) {
                    return makeResult(PlanStatus.EXHAUSTED, new ArrayDeque<>(), ExhaustReason.NODE_LIMIT);
                }
                if (maxPlanTicks > 0 && planTicks > maxPlanTicks) {
                    return makeResult(PlanStatus.EXHAUSTED, new ArrayDeque<>(), ExhaustReason.PLANNING_BUDGET);
                }
                edge=0;
            }
            var from = current.at;
            var parent = current;
            int maxEdges = allowDiagonal ? 34 : 22;
            int index = edge++;
            if (edge == maxEdges) current=null;
            final BlockPos at;
            final double horizStep;
            if (index < 20) {
                at = from.relative(SIDES[index/5]).above(HEIGHTS[index%5]);
                horizStep = 1.0;
            } else if (index < 22) {
                at = from.above(index == 20 ? 1 : -1);
                horizStep = 1.0;
            } else {
                int di = index - 22;
                int[] d = DIAGS[di / 3];
                at = from.offset(d[0], DIAG_HEIGHTS[di % 3], d[1]);
                horizStep = 1.41421356;
            }
            if (at.distSqr(start) > 40*40) continue;
            if (!isLoaded.test(at)) {
                hitUnloadedBoundary = true;
                continue;
            }
            int dy = at.getY() - from.getY();
            // Heavily penalize irreversible 2-3 block cliff drops so the bot takes 1-block slopes and never traps itself in pits/canyons!
            double vertPenalty = dy <= -3 ? 24.0 : (dy == -2 ? 10.0 : Math.abs(dy) * 0.4);
            double cost = parent.cost + horizStep + vertPenalty + stepPenalty.applyAsDouble(at);
            if (excluded.contains(at) || costs.getOrDefault(at,Double.MAX_VALUE)<=cost
                || !traversable.test(from,at)) continue;
            costs.put(at,cost);
            open.add(new Node(at,parent,cost,cost+Math.sqrt(at.distSqr(goal))));
            if (costs.size() >= maxDiscoveredNodes) {
                return makeResult(PlanStatus.EXHAUSTED, new ArrayDeque<>(), ExhaustReason.NODE_LIMIT);
            }
        } while (System.nanoTime()<deadline);
        if (maxPlanTicks > 0 && planTicks >= maxPlanTicks) {
            return makeResult(PlanStatus.EXHAUSTED, new ArrayDeque<>(), ExhaustReason.PLANNING_BUDGET);
        }
        return makeResult(PlanStatus.PENDING, null, ExhaustReason.NONE);
    }

    int discoveredNodes() { return costs.size(); }
    int expandedNodes() { return expandedNodes; }
    int openSize() { return open.size(); }
    int planTicks() { return planTicks; }
    BlockPos bestPartial() { return bestNode == null ? null : bestNode.at; }
}
