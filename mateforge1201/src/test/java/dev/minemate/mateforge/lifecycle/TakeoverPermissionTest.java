package dev.minemate.mateforge.lifecycle;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TakeoverPermissionTest {
    @Test void onlyOnlineRealOwnerOrListedOperator() {
        assertTrue(MateManager.allowed(true,true,0));
        assertTrue(MateManager.allowed(true,false,2));
        assertFalse(MateManager.allowed(true,false,0)); // LAN shared cheats are not an ops entry
        assertFalse(MateManager.allowed(true,false,1));
        assertFalse(MateManager.allowed(false,true,4));
    }
}
