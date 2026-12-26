package dev.minemate.mateforge.interaction;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.minemate.mateforge.interaction.MiningController.*;

class MiningControllerTest {
    @Test void aliasesRespectTagsAndVanillaPlantIds() {
        var modded=ResourceLocation.fromNamespaceAndPath("example","canopy");
        assertTrue(matches("leaves",modded,() -> false,() -> true));
        assertFalse(matches("leaves",modded,() -> true,() -> false));
        assertTrue(matches("grass",ResourceLocation.fromNamespaceAndPath("minecraft","fern"),() -> false,() -> false));
        assertFalse(matches("grass",ResourceLocation.fromNamespaceAndPath("example","grass"),() -> false,() -> false));
    }
    @Test void bestSlotKeepsEquippedToolOnSpeedTieAndSwitchesWhenStrictlyFaster() {
        // Keeps current slot (e.g. player-equipped shears/knife/silk-touch tool) when speeds tie.
        assertEquals(4,selectBestSlot(4,i -> 1.0f,i -> true));
        // Switches when another slot is strictly faster.
        assertEquals(7,selectBestSlot(4,i -> i==7 ? 4.0f : 1.0f,i -> true));
        // Replaces current slot when it cannot harvest the target block.
        assertEquals(2,selectBestSlot(4,i -> i==4 ? 6.0f : 2.0f,i -> i==2));
    }
    @Test void rayUsesOutlineOnlyForEmptyCollision() {
        assertEquals(ClipContext.Block.OUTLINE,clipMode(true));
        assertEquals(ClipContext.Block.COLLIDER,clipMode(false));
    }
    @Test void slowBreakHasThirtyTickGraceAndStrictCutoff() {
        assertFalse(tooSlow(0.00001f,29));
        assertTrue(tooSlow(0.00001f,30));
        assertTrue(tooSlow(0,31));
        assertFalse(tooSlow(0.001f,30));
        assertFalse(tooSlow(0.1f,100));
    }
}
