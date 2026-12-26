package dev.minemate.mateforge.quest;

import com.google.gson.JsonObject;
import dev.minemate.mateforge.task.MateTask;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QuestProviderTest {
    @Test void absentProviderIsNeverInitializedAndWritesAreUnsupported() {
        var fallback=QuestProviderRegistry.select(false,() -> fail());
        assertInstanceOf(VanillaAdvancementsProvider.class,fallback);
        for (String tool:new String[]{"claim_reward","submit_quest"})
            assertEquals(Map.of("ok",false,"error","unsupported"),fallback.run(null,new MateTask(0,tool,new JsonObject())));
    }
    @Test void incompatibleModFallsBackOnLinkageFailure() {
        assertInstanceOf(VanillaAdvancementsProvider.class,QuestProviderRegistry.select(true,() -> {
            throw new NoClassDefFoundError("missing API");
        }));
    }
    @Test void customProviderReceivesValidatedQuery() {
        QuestProvider spi=(player,q) -> Map.of("query",q);
        var args=new JsonObject();
        args.addProperty("filter","in_progress");
        args.addProperty("chapter","first");
        args.addProperty("limit",8000);
        var provider=QuestProviderRegistry.select(true,() -> spi);
        var result=provider.run(null,new MateTask(0,"list_quests",args));
        var q=(QuestProvider.Query)result.get("query");
        assertEquals(100,q.limit());
        assertTrue(q.matches("01","First"));
        assertFalse(q.matches("02","Second"));
        assertTrue(q.accepts("in_progress",false));
        assertFalse(q.accepts("available",false));
        assertThrows(IllegalArgumentException.class,() -> new QuestProvider.Query("unknown","",1));
    }
    @Test void claimableIsSubsetOfCompleted() {
        var query=new QuestProvider.Query("claimable","",10);
        assertTrue(query.accepts("completed",true));
        assertFalse(query.accepts("completed",false));
        assertTrue(new QuestProvider.Query("completed","",10).accepts("completed",true));
    }
}
