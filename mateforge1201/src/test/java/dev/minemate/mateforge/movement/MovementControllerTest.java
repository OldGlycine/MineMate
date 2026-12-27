package dev.minemate.mateforge.movement;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MovementControllerTest {
    @Test void waterSurvivalTruthTable() {
        for (boolean underwater : new boolean[]{false, true})
            for (boolean water : new boolean[]{false, true})
                for (boolean grounded : new boolean[]{false, true})
                    for (boolean flying : new boolean[]{false, true})
                        for (int air : new int[]{-20, 0, 299, 300}) {
                            boolean expected;
                            if (flying) expected = false;
                            else if (underwater) expected = true;
                            else if (!water) expected = false;
                            else if (!grounded) expected = true;
                            else expected = air < 300;
                            assertEquals(expected, MovementController.shouldAutoFloat(
                                underwater, water, grounded, air, 300, flying),
                                "underwater=" + underwater + ", water=" + water + ", ground=" + grounded
                                    + ", flying=" + flying + ", air=" + air);
                        }
    }

    @Test void customMaximumAirIsRespected() {
        assertFalse(MovementController.shouldAutoFloat(false, true, true, 600, 600, false));
        assertTrue(MovementController.shouldAutoFloat(false, true, true, 599, 600, false));
        assertFalse(MovementController.shouldAutoFloat(false, false, false, 0, 600, false));
    }
}
