package dev.minemate.mateforge.interaction;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MenuAccessTest {
    @Test void ghostOverridesPlayerClassificationAndCannotBeClicked() {
        assertEquals("ghost",MenuAccess.role(false,true));
        assertEquals("ghost",MenuAccess.role(true,true));
        assertEquals("machine",MenuAccess.role(false,false));
        assertEquals("player",MenuAccess.role(true,false));
        assertThrows(IllegalStateException.class,() -> MenuAccess.guard(true,true));
        assertThrows(IllegalStateException.class,() -> MenuAccess.guard(false,false));
        MenuAccess.guard(false,true);
    }
    @Test void staleContainerAndStaleStateBothFail() {
        MenuAccess.version(3,2,3,2);
        assertThrows(IllegalStateException.class,() -> MenuAccess.version(3,2,4,2));
        assertThrows(IllegalStateException.class,() -> MenuAccess.version(3,2,3,3));
    }
    @Test void noPartialPickupFromOutput() {
        assertThrows(IllegalStateException.class,() -> MenuAccess.amount(8,3,false));
        MenuAccess.amount(8,8,false);
        MenuAccess.amount(8,3,true);
        assertThrows(IllegalStateException.class,() -> MenuAccess.amount(8,9,true));
    }
    @Test void exactDeltasAndEmptyCursorRequired() {
        for (int source=1;source<=64;source++) for (int n=1;n<=source;n++) {
            assertTrue(MenuAccess.conserved(source,0,source-n,n,n,0));
            assertFalse(MenuAccess.conserved(source,0,source-n,n,n,1));
            assertFalse(MenuAccess.conserved(source,0,source,n,n,0));
            assertFalse(MenuAccess.conserved(source,0,source-n,n-1,n,0));
        }
    }
}
