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
}
