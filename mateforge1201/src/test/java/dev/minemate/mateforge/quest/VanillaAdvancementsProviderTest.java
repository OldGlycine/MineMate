package dev.minemate.mateforge.quest;

import java.util.Map;
import net.minecraft.advancements.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VanillaAdvancementsProviderTest {
    @Test void advancementProgressAndDependencyStates() {
        assertEquals("completed",VanillaAdvancementsProvider.status(true,true,false));
        assertEquals("in_progress",VanillaAdvancementsProvider.status(false,true,true));
        assertEquals("available",VanillaAdvancementsProvider.status(false,false,true));
        assertEquals("locked",VanillaAdvancementsProvider.status(false,false,false));
    }
    @Test void readsNativeCriteriaWithoutGrantingMissingProgress() {
        var progress=new AdvancementProgress();
        progress.update(Map.of("first",new Criterion(),"second",new Criterion()),
            new String[][]{{"first"},{"second"}});
        assertTrue(progress.grantProgress("first"));
        var rows=VanillaAdvancementsProvider.criteria(progress);
        assertEquals(2,rows.size());
        assertEquals("first",rows.get(0).get("id"));
        assertEquals(true,rows.get(0).get("completed"));
        assertEquals("second",rows.get(1).get("id"));
        assertEquals(false,rows.get(1).get("completed"));
        assertFalse(progress.isDone());
        assertTrue(progress.grantProgress("second"));
        assertTrue(progress.isDone());
        assertTrue(VanillaAdvancementsProvider.criteria(progress).stream()
            .allMatch(row -> Boolean.TRUE.equals(row.get("completed"))));
    }
    @Test void criteriaHaveBooleanProgress() {
        assertEquals(Map.of("id","a","title","a","progress",1,"max",1,"completed",true),
            VanillaAdvancementsProvider.criterion("a",true));
        assertEquals(0,VanillaAdvancementsProvider.criterion("b",false).get("progress"));
    }
}
