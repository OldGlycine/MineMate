package dev.minemate.mateforge.recipe;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IngredientMatcherTest {
    @Test void specificIngredientReclaimsStackFromTag() {
        assertArrayEquals(new int[]{1,0},IngredientMatcher.assign(
            new boolean[][]{{true,true},{true,false}},new int[]{1,1}));
    }
    @Test void capacityAndEmptySlots() {
        var input=new boolean[][]{{true},{false},{true},{true}};
        assertArrayEquals(new int[]{0,-1,0,-1},IngredientMatcher.assign(input,new int[]{2}));
        assertArrayEquals(new int[]{0,-1,-1,-1},IngredientMatcher.assign(input,new int[]{1}));
    }
    @Test void maximumMatchingForAllThreeSlotPatterns() {
        for (int mask=0;mask<512;mask++) {
            boolean[][] possible=new boolean[3][3];
            for (int i=0;i<9;i++) possible[i/3][i%3]=(mask&(1<<i))!=0;
            for (int[] capacity:new int[][]{{1,1,1},{2,1,0},{0,0,3}}) {
                var result=IngredientMatcher.assign(possible,capacity);
                int[] used=new int[3];
                int total=0;
                for (int i=0;i<3;i++) if (result[i]>=0) {
                    assertTrue(possible[i][result[i]]);
                    assertTrue(++used[result[i]]<=capacity[result[i]]);
                    total++;
                }
                assertEquals(optimum(possible,capacity,0),total);
            }
        }
    }
    private int optimum(boolean[][] possible,int[] cap,int row) {
        if (row==3) return 0;
        int best=optimum(possible,cap,row+1);
        for (int i=0;i<3;i++) if (possible[row][i] && cap[i]>0) {
            cap[i]--;
            best=Math.max(best,1+optimum(possible,cap,row+1));
            cap[i]++;
        }
        return best;
    }
}
