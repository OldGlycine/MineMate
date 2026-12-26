package dev.minemate.mateforge.interaction;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import java.util.function.Predicate;

public final class ItemsAccess {
    public static String id(ItemStack s) { return BuiltInRegistries.ITEM.getKey(s.getItem()).toString(); }
    public static String full(String value) { return value.contains(":") ? value : "minecraft:"+value; }
    public static String shortName(ItemStack s) {
        String key = id(s);
        return key.startsWith("minecraft:") ? key.substring(10) : key;
    }
    public static int count(ServerPlayer p,String item) {
        return p.getInventory().items.stream().filter(s -> !s.isEmpty() && id(s).equals(full(item)))
            .mapToInt(ItemStack::getCount).sum();
    }
    static int total(ServerPlayer p) { return p.getInventory().items.stream().mapToInt(ItemStack::getCount).sum(); }
    public static void select(ServerPlayer p, int slot) {
        var inv=p.getInventory();
        if (slot<9) inv.selected=slot;
        else inv.pickSlot(slot);
        if (dev.minemate.mateforge.lifecycle.MateManager.INSTANCE.real(p)) {
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket(inv.selected));
            p.containerMenu.broadcastChanges();
        }
    }
    static void equip(ServerPlayer p, Predicate<ItemStack> test) {
        for (int i=0;i<36;i++) {
            var stack=p.getInventory().getItem(i);
            if (!stack.isEmpty() && test.test(stack)) { select(p,i); return; }
        }
        throw new IllegalStateException("item_not_found");
    }
}
