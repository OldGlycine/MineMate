package dev.minemate.mateforge.recipe;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MachineRecipesTest {
    public static class Content {
        public long amount=12;
        public String inner="input";
        public Object throwing() { throw new IllegalStateException("optional adapter failed"); }
    }
    @Test void optionalReflectionIsSafeAndRetainsQuantities() {
        var content=new Content();
        assertEquals(12L,MachineRecipes.amount(content,1));
        assertEquals("input",MachineRecipes.read(content,"throwing","absent","inner"));
        assertNull(MachineRecipes.read(null,"inner"));
        assertNull(MachineRecipes.read(content,"missing"));
        assertEquals(1,MachineRecipes.values(Map.of("key",content)).size());
        assertEquals(List.of("a","b"),MachineRecipes.values(new String[]{"a","b"}));
    }
    @Test void searchMatchesSecondaryAndFluidOutputsWithoutPlanner() {
        var recipe=Map.<String,Object>of("output","example:alloy","outputs",List.of(Map.of("item","other:byproduct","count",3)),
            "fluid_outputs",List.of(Map.of("fluid","example:liquid","count",144)),"station","example:machine");
        assertTrue(MachineRecipes.matches(recipe,"alloy"));
        assertTrue(MachineRecipes.matches(recipe,"other:byproduct"));
        assertTrue(MachineRecipes.matches(recipe,"liquid"));
        assertFalse(MachineRecipes.matches(recipe,"example:machine"));
        assertFalse(MachineRecipes.matches(recipe,""));
    }
}
