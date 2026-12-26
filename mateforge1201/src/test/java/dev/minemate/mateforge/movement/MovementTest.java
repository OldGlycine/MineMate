package dev.minemate.mateforge.movement;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class MovementTest {
    @Test void minecraftHeading() {
        assertEquals(0, MovementController.yaw(0,1),0.001);
        assertEquals(-90,MovementController.yaw(1,0),0.001);
        assertEquals(90,MovementController.yaw(-1,0),0.001);
    }
    @Test void smoothYawWrapsAcrossBoundaryAndLimitsTurnRate() {
        // 90-degree turn is rate-limited to maxStepDeg
        assertEquals(-28f, ClientInputDriver.smoothYaw(0f, -90f, 28f), 0.001f);
        // Shortest path across ±180° boundary (170° -> -170° is +20°, within 28°)
        assertEquals(-170f, ClientInputDriver.smoothYaw(170f, -170f, 28f), 0.001f);
        // 170° -> -140° is +50°, rate-limited to +28° (198°)
        assertEquals(198f, ClientInputDriver.smoothYaw(170f, -140f, 28f), 0.001f);
    }
}
