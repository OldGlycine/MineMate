package dev.minemate.mateforge.movement;

import java.util.*;
import java.util.function.BiPredicate;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Incremental A*. A node is the block containing the player's feet. */
public final class PathPlanner {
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
    private final boolean allowDiagonal;
    private final double range;
    private Node current;
    private int edge;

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
        }, true);
    }
    PathPlanner(BlockPos start,BlockPos goal,double range,Set<BlockPos> excluded,
                BiPredicate<BlockPos,BlockPos> traversable) {
        this(start,goal,range,excluded,traversable,at -> 0.0,false);
    }
    PathPlanner(BlockPos start,BlockPos goal,double range,Set<BlockPos> excluded,
                BiPredicate<BlockPos,BlockPos> traversable,
                java.util.function.ToDoubleFunction<BlockPos> stepPenalty,
                boolean allowDiagonal) {
        this.start = start;
        this.traversable = traversable;
        this.stepPenalty = stepPenalty;
        this.allowDiagonal = allowDiagonal;
        this.goal = goal;
        this.range = range;
        this.excluded = excluded;
        open.add(new Node(start,null,0,0));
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

    // null means pending. Empty means exhausted. Resume within a node, including on slow modded terrain.
    Deque<BlockPos> advance() { return advance(System.nanoTime()+550_000); }

    Deque<BlockPos> advance(long deadline) {
        do {
            if (current==null) {
                current = open.poll();
                if (current==null || costs.size()>8192) return new ArrayDeque<>();
                if (current.cost>costs.get(current.at)) { current=null; continue; }
                if (current.at.distSqr(goal)<=range*range ||
                    (start.distSqr(goal)>24*24 && start.distSqr(current.at)>=22*22
                     && current.at.distSqr(goal)<start.distSqr(goal))) {
                    Deque<BlockPos> path = new ArrayDeque<>();
                    for (Node n=current;n.parent!=null;n=n.parent) path.addFirst(n.at);
                    return path;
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
            int dy = at.getY() - from.getY();
            // Heavily penalize irreversible 2-3 block cliff drops so the bot takes 1-block slopes and never traps itself in pits/canyons!
            double vertPenalty = dy <= -3 ? 24.0 : (dy == -2 ? 10.0 : Math.abs(dy) * 0.4);
            double cost = parent.cost + horizStep + vertPenalty + stepPenalty.applyAsDouble(at);
            if (at.distSqr(start)>40*40 || excluded.contains(at) || costs.getOrDefault(at,Double.MAX_VALUE)<=cost
                || !traversable.test(from,at)) continue;
            costs.put(at,cost);
            open.add(new Node(at,parent,cost,cost+Math.sqrt(at.distSqr(goal))));
        } while (System.nanoTime()<deadline);
        return null;
    }
}
