package dev.minemate.mateforge.interaction;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EquipmentAndChestTest {
    @Test void armorUsesDeclaredSlotShieldsUseOffhandAndWeaponsStayInMainhand() {
        for (var slot:List.of(EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET))
            assertEquals(slot,CombatAndNeeds.equipmentSlot(slot,false));
        assertEquals(EquipmentSlot.OFFHAND,CombatAndNeeds.equipmentSlot(null,true));
        assertEquals(EquipmentSlot.MAINHAND,CombatAndNeeds.equipmentSlot(null,false));
        assertEquals(EquipmentSlot.MAINHAND,CombatAndNeeds.equipmentSlot(EquipmentSlot.MAINHAND,false));
    }
    @Test void swapsWornItemIntoVacatedSlotEvenWhenInventoryIsFull() {
        var inventory=new ArrayList<>(List.of("tool","new armor","material"));
        var equipped=new ArrayList<String>();
        CombatAndNeeds.swapEquipment(inventory,1,"old armor",equipped::add);
        assertEquals(List.of("tool","old armor","material"),inventory);
        assertEquals(List.of("new armor"),equipped);
        CombatAndNeeds.swapEquipment(inventory,0,"old shield",equipped::add);
        assertEquals("tool",equipped.get(1));
        assertEquals("old shield",inventory.get(0));
    }
    @Test void busyMenuFailsBeforeAnyNavigation() {
        assertEquals("menu_busy",assertThrows(IllegalStateException.class,
            () -> BlockInteraction.requireFreeMenu(true)).getMessage());
        BlockInteraction.requireFreeMenu(false);
    }
    @Test void checksBothHalvesUsingNativeObstructionPredicate() {
        var a=new BlockPos(1,2,3); var b=a.east();
        assertNull(BlockInteraction.blockedHalf(a,b,p -> false));
        assertEquals(a,BlockInteraction.blockedHalf(a,b,p -> p.equals(a)));
        assertEquals(b,BlockInteraction.blockedHalf(a,b,p -> p.equals(b)));
        assertNull(BlockInteraction.blockedHalf(a,null,p -> p.equals(b)));
    }
}
