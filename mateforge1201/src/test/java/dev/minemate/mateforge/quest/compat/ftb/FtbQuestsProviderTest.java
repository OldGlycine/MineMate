package dev.minemate.mateforge.quest.compat.ftb;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FtbQuestsProviderTest {
    @Test void exactHexIdsPreserveUnsignedBits() {
        assertEquals(-1L,FtbQuestsProvider.parseId("FFFFFFFFFFFFFFFF"));
        assertEquals(16L,FtbQuestsProvider.parseId("0000000000000010"));
        assertThrows(IllegalArgumentException.class,() -> FtbQuestsProvider.parseId("10"));
        assertThrows(IllegalArgumentException.class,() -> FtbQuestsProvider.parseId("FFFFFFFFFFFFFFFG"));
    }
    @Test void everyClaimGuardIsRequired() {
        for (int i=0;i<32;i++) assertEquals(i==18,FtbQuestsProvider.eligible(
            (i&1)!=0,(i&2)!=0,(i&4)!=0,(i&8)!=0,(i&16)!=0));
    }
    @Test void noImplicitChoice() {
        assertEquals("choice_required",assertThrows(IllegalArgumentException.class,
            () -> FtbQuestsProvider.choiceIndex("",3)).getMessage());
        assertThrows(IllegalArgumentException.class,() -> FtbQuestsProvider.choiceIndex("-1",3));
        assertThrows(IllegalArgumentException.class,() -> FtbQuestsProvider.choiceIndex("3",3));
        assertEquals(0,FtbQuestsProvider.choiceIndex("0",3));
    }
}
