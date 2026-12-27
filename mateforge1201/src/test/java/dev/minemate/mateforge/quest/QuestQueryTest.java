package dev.minemate.mateforge.quest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QuestQueryTest {
    @Test void supportsSearchQuestIdAndLockedFilter() {
        assertThrows(IllegalArgumentException.class, () -> new QuestProvider.Query("bad", "", 10));
        var sq = new QuestProvider.Query("all", "", 20, "石锹", "");
        assertTrue(sq.matchesSearch("Hello World", "石锹", "minecraft:stone_shovel"));
        assertFalse(sq.matchesSearch("Hello World", "铁锭", "minecraft:iron_ingot"));
        var idq = new QuestProvider.Query("locked", "", 10, "", "3BC9246D8FD4B649");
        assertTrue(idq.matchesQuestId("3bc9246d8fd4b649"));
        assertFalse(idq.matchesQuestId("19EFE14C82DDAB67"));
        assertTrue(idq.accepts("locked", false));
        assertFalse(idq.accepts("available", false));
    }
}
