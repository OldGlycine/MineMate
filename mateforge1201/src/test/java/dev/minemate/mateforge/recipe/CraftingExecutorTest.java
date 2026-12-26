package dev.minemate.mateforge.recipe;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CraftingExecutorTest {
    @Test void synchronousResultIsReadyImmediately() {
        var pending=new CraftingExecutor.Pending("test:wood","test:boards",4,false);
        assertTrue(pending.ready("test:boards",4));
    }

    @Test void delayedResultsWorkForBootstrapAndTable() {
        for (boolean bootstrap:new boolean[]{true,false}) {
            var pending=new CraftingExecutor.Pending("test:recipe","test:output",bootstrap?4:9,bootstrap);
            assertFalse(pending.ready("minecraft:air",0));
            assertFalse(pending.ready("minecraft:air",0));
            assertTrue(pending.ready("test:output",1));
        }
    }

    @Test void wrongNonEmptyResultFailsBeforePickup() {
        var pending=new CraftingExecutor.Pending("test:recipe","test:output",9,false);
        var error=assertThrows(IllegalStateException.class,()->pending.ready("test:other",3));
        assertEquals("result_mismatch:test:recipe got=test:otherx3",error.getMessage());
    }

    @Test void permanentlyEmptyResultTimesOutAfterFullUpdateInterval() {
        var pending=new CraftingExecutor.Pending("test:recipe","test:output",9,false);
        for (int i=0;i<=100;i++) assertFalse(pending.ready("minecraft:air",0));
        var error=assertThrows(IllegalStateException.class,()->pending.ready("minecraft:air",0));
        assertEquals("result_mismatch:test:recipe got=minecraft:airx0",error.getMessage());
    }
}
