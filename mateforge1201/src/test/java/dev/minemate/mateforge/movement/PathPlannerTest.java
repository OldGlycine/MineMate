package dev.minemate.mateforge.movement;

import java.util.*;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PathPlannerTest {
    private static final BlockPos START=new BlockPos(0,64,0);

    @Test void resumesMidNodeAndAvoidsWallAndBlacklist() {
        var goal=START.south(8);
        var wall=Set.of(START.south(4),START.south(4).west(),START.south(4).east());
        var blacklisted=START.south(4).west(2);
        var plan=new PathPlanner(START,goal,0,Set.of(blacklisted),
            (a,b)->b.getY()==64 && !wall.contains(b));
        Deque<BlockPos> path=null;
        for (int i=0;i<20000 && path==null;i++) path=plan.advance(Long.MIN_VALUE);
        assertNotNull(path);
        assertTrue(path.contains(START.south(4).east(2)));
        assertEquals(12,path.size());
        assertEquals(goal,path.getLast());
    }
    @Test void rejectsDeepFallAndAllowsSingleStep() {
        var step=START.east().above();
        var floor=step.east().below(3);
        var cells=Set.of(step,floor);
        var plan=new PathPlanner(START,floor,0,Set.of(),(a,b)->cells.contains(b));
        assertEquals(List.of(step,floor),List.copyOf(plan.advance(Long.MAX_VALUE)));
        var deep=START.east().below(4);
        assertTrue(new PathPlanner(START,deep,0,Set.of(),(a,b)->b.equals(deep)).advance(Long.MAX_VALUE).isEmpty());
    }
    @Test void longTripsReturnLocalSegment() {
        var plan=new PathPlanner(START,START.north(100),0,Set.of(),(a,b)->b.getY()==64);
        var path=plan.advance(Long.MAX_VALUE);
        assertEquals(22,path.size());
        assertEquals(START.north(22),path.getLast());
    }
    @Test void simplifyPathEliminatesDiagonalStaircaseWithoutClippingCornersOrSteps() {
        // 1) Open flat 10-step Manhattan staircase (0,0)->(5,5) collapses into 1 direct waypoint (zero Z-jitter!)
        List<BlockPos> staircase = List.of(
            START.east(1), START.east(1).south(1),
            START.east(2).south(1), START.east(2).south(2),
            START.east(3).south(2), START.east(3).south(3),
            START.east(4).south(3), START.east(4).south(4),
            START.east(5).south(4), START.east(5).south(5)
        );
        var flat = NavigationService.simplifyPath(START, staircase, pos -> pos.getY() == 64);
        assertEquals(List.of(START.east(5).south(5)), flat);

        // 2) Corner wall at (0,64,1) prevents cutting diagonally from (0,64,0) to (1,64,1)!
        var blocked = Set.of(START.south(1));
        var corner = NavigationService.simplifyPath(
            START,
            List.of(START.east(1), START.east(1).south(1)),
            pos -> pos.getY() == 64 && !blocked.contains(pos)
        );
        assertEquals(List.of(START.east(1), START.east(1).south(1)), corner);

        // 3) Elevation step (y=64 -> y=65) is preserved intact!
        var stepPath = List.of(START.east(1), START.east(2).above(), START.east(3).above());
        var stepped = NavigationService.simplifyPath(START, stepPath, pos -> true);
        assertEquals(stepPath, stepped);
    }
    @Test void prefersReversibleSlopeOverIrreversibleCliffDrop() {
        // Direct drop: START(0,64,0) -> (1,62,0) (2-block drop!) -> (2,62,0)
        // Reversible slope detour: START(0,64,0) -> (0,63,1) -> (1,63,1) -> (2,62,1) -> (2,62,0)
        var goal = new BlockPos(2, 62, 0);
        var cells = Set.of(
            START,
            new BlockPos(1, 62, 0),
            new BlockPos(0, 63, 1),
            new BlockPos(1, 63, 1),
            new BlockPos(2, 62, 1),
            goal
        );
        var plan = new PathPlanner(START, goal, 0, Set.of(), (a, b) -> cells.contains(b));
        var path = plan.advance(Long.MAX_VALUE);
        assertNotNull(path);
        assertEquals(new BlockPos(0, 63, 1), path.getFirst(), "Should take 1-block slope instead of 2-block cliff drop");
        assertEquals(goal, path.getLast());
    }
    @Test void diagonalMovesShortcutHillyTerrain() {
        // Diagonal uphill from (0,64,0) -> (1,65,1) -> (2,66,2) takes only 2 steps instead of 4 Manhattan steps!
        var goal = new BlockPos(2, 66, 2);
        var plan = new PathPlanner(START, goal, 0, Set.of(),
            (a, b) -> b.getY() == 64 + Math.max(b.getX(), b.getZ()),
            p -> 0.0,
            true);
        var path = plan.advance(Long.MAX_VALUE);
        assertNotNull(path);
        assertEquals(2, path.size());
        assertEquals(goal, path.getLast());
    }

    @Test void preflightRejectsAirborneGoalOutsideRangeButAcceptsValidEndpointInsideRadius() {
        // Incident case: cliff drop where ground is at y=72, requested goal is (128, 75, 16) with range=1 (all cells inside r=1 are air!)
        BlockPos goal = new BlockPos(128, 75, 16);
        var noEndpoint = NavigationService.preflightAcceptanceRegion(
            goal, 1.0, pos -> true, pos -> pos.getY() == 72
        );
        assertEquals(NavigationService.PreflightOutcome.NO_ADMISSIBLE_ENDPOINT, noEndpoint);

        // With range=3, (128, 72, 16) IS inside the 3D sphere -> MUST NOT reject!
        var reachableEndpoint = NavigationService.preflightAcceptanceRegion(
            goal, 3.0, pos -> true, pos -> pos.getY() == 72
        );
        assertEquals(NavigationService.PreflightOutcome.ADMISSIBLE, reachableEndpoint);

        // Solid ore/chest target at (10, 64, 10) with range=2.6 has adjacent walkable cells at (11, 64, 10) -> MUST accept!
        BlockPos ore = new BlockPos(10, 64, 10);
        var adjacentWalkable = NavigationService.preflightAcceptanceRegion(
            ore, 2.6, pos -> true, pos -> !pos.equals(ore) && pos.getY() == 64
        );
        assertEquals(NavigationService.PreflightOutcome.ADMISSIBLE, adjacentWalkable);

        // Unloaded chunk inside acceptance region -> MUST report UNKNOWN, never NO_ADMISSIBLE_ENDPOINT!
        var unloaded = NavigationService.preflightAcceptanceRegion(
            goal, 2.0, pos -> !pos.equals(goal.below()), pos -> false
        );
        assertEquals(NavigationService.PreflightOutcome.UNKNOWN_UNLOADED_OR_LARGE, unloaded);

        // Expired per-tick slice deadline -> MUST bail out cleanly as UNKNOWN instead of stalling a tick!
        var sliceExceeded = NavigationService.preflightAcceptanceRegion(
            goal, 3.0, pos -> true, pos -> false, Long.MIN_VALUE
        );
        assertEquals(NavigationService.PreflightOutcome.UNKNOWN_UNLOADED_OR_LARGE, sliceExceeded);
    }

    @Test void projectDownSurfaceFindsCliffGroundWithoutTunnelingRoofsOrUnloadedChunks() {
        // 1) Open air above cliff ground at y=68 -> projects cleanly from y=75 to y=68
        BlockPos airGoal = new BlockPos(131, 75, 16);
        BlockPos snapped = NavigationService.projectDownSurface(
            airGoal, 16, pos -> true, pos -> pos.getY() > 68, pos -> pos.getY() == 68
        );
        assertEquals(new BlockPos(131, 68, 16), snapped);

        // 2) Multi-floor indoor building: solid roof at y=73 blocks downward projection (never tunnels to y=68 floor!)
        BlockPos aboveRoof = new BlockPos(131, 75, 16);
        BlockPos blockedByRoof = NavigationService.projectDownSurface(
            aboveRoof, 16, pos -> true, pos -> pos.getY() != 73 && pos.getY() > 68, pos -> pos.getY() == 68
        );
        assertNull(blockedByRoof, "Must never tunnel downward through a solid roof/floor");

        // 3) Unloaded chunk stops projection safely
        BlockPos stoppedUnloaded = NavigationService.projectDownSurface(
            airGoal, 16, pos -> pos.getY() >= 72, pos -> true, pos -> pos.getY() == 68
        );
        assertNull(stoppedUnloaded);
    }

    @Test void detailedPlannerDistinguishesExhaustionReasonsAndTracksBestPartial() {
        // 1) Node limit exhaustion reports NODE_LIMIT + bestPartial closer to goal
        var blockedGoal = START.south(30);
        var limited = new PathPlanner(
            START, blockedGoal, 0, Set.of(),
            (a, b) -> b.getY() == 64 && b.getZ() < 10,
            p -> 0.0,
            p -> true,
            false,
            15, 64, 0
        );
        var r1 = limited.advanceDetailed(Long.MAX_VALUE);
        assertEquals(PathPlanner.PlanStatus.EXHAUSTED, r1.status());
        assertEquals(PathPlanner.ExhaustReason.NODE_LIMIT, r1.reason());
        assertNotNull(r1.bestPartial());
        assertTrue(r1.bestPartial().getZ() > 0, "Should record closest explored partial progress");

        // 2) Planning tick budget exhaustion terminates cleanly at maxPlanTicks
        var budgeted = new PathPlanner(
            START, blockedGoal, 0, Set.of(),
            (a, b) -> b.getY() == 64,
            p -> 0.0,
            p -> true,
            false,
            1500, 4096, 3
        );
        PathPlanner.PlanResult r2 = null;
        for (int i = 0; i < 5; i++) {
            r2 = budgeted.advanceDetailed(Long.MIN_VALUE);
            if (r2.status() != PathPlanner.PlanStatus.PENDING) break;
        }
        assertNotNull(r2);
        assertEquals(PathPlanner.PlanStatus.EXHAUSTED, r2.status());
        assertEquals(PathPlanner.ExhaustReason.PLANNING_BUDGET, r2.reason());
        assertEquals(3, r2.planTicks());

        // 3) Unloaded chunk boundary reports UNLOADED_BOUNDARY instead of NO_PATH_IN_DOMAIN
        var unloadedPlan = new PathPlanner(
            START, START.south(12), 0, Set.of(),
            (a, b) -> b.getY() == 64 && b.getX() == 0,
            p -> 0.0,
            p -> p.getZ() <= 4,
            false,
            500, 1000, 0
        );
        var r3 = unloadedPlan.advanceDetailed(Long.MAX_VALUE);
        assertEquals(PathPlanner.PlanStatus.EXHAUSTED, r3.status());
        assertEquals(PathPlanner.ExhaustReason.UNLOADED_BOUNDARY, r3.reason());
        assertTrue(r3.hitUnloadedBoundary());

        // 4) Long-range trip reports SEGMENT_PATH distinctly from GOAL_PATH
        var segPlan = new PathPlanner(START, START.north(100), 0, Set.of(), (a, b) -> b.getY() == 64);
        var r4 = segPlan.advanceDetailed(Long.MAX_VALUE);
        assertEquals(PathPlanner.PlanStatus.SEGMENT_PATH, r4.status());
        assertEquals(START.north(22), r4.path().getLast());
    }
}
