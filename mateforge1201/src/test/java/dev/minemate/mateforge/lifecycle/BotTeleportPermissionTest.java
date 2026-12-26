package dev.minemate.mateforge.lifecycle;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BotTeleportPermissionTest {
    @Test void cheatsOffRejectsEveryModeAndTarget() {
        for (boolean bot : new boolean[]{false,true})
            for (boolean human : new boolean[]{false,true})
                assertFalse(MateManager.allowBotTeleportToPlayer(false,bot,human));
    }
    @Test void takeoverCannotTeleport() {
        assertFalse(MateManager.allowBotTeleportToPlayer(true,false,true));
        assertFalse(MateManager.allowBotTeleportToPlayer(true,false,false));
    }
    @Test void nonHumanCannotBeDestination() {
        assertFalse(MateManager.allowBotTeleportToPlayer(true,true,false));
    }
    @Test void cheatsBotAndRealHumanRequiredTogether() {
        assertTrue(MateManager.allowBotTeleportToPlayer(true,true,true));
    }
}
