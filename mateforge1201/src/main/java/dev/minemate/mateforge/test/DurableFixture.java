package dev.minemate.mateforge.test;

import dev.minemate.mateforge.recipe.RecipeIndex;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraftforge.common.crafting.IShapedRecipe;
import java.util.*;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

/** Derive expected inventory from the recipe on copies, before clicking a real 3x3 menu. */
record DurableFixture(String recipe,String output,int amount,String tool,int damage,Map<String,Integer> expected) {
    static Map<String,Integer> contents(ServerPlayer p) {
        var map=new TreeMap<String,Integer>();
        for (var s:p.getInventory().items) if (!s.isEmpty()) map.merge(id(s),s.getCount(),Integer::sum);
        return map;
    }
    static DurableFixture prepare(ServerPlayer p) {
        for (var entry:RecipeIndex.current.crafting()) {
            try {
                var fixture=tryRecipe(p,entry);
                if (fixture!=null) return fixture;
            } catch (RuntimeException ex) {
                com.mojang.logging.LogUtils.getLogger().debug("Unsupported fixture {}",entry.recipe().getId(),ex);
            }
        }
        throw new IllegalStateException("No matching durable GT recipe with verified remainder");
    }
    private static DurableFixture tryRecipe(ServerPlayer p,RecipeIndex.Entry entry) {
        var recipe=(CraftingRecipe)entry.recipe();
        var list=entry.ingredients();
        int width=recipe instanceof IShapedRecipe<?> shaped ? shaped.getRecipeWidth() : 3;
        if (width<1 || width>3 || list.size()>width*3 || !recipe.canCraftInDimensions(3,3)) return null;
        var inputs=NonNullList.withSize(9,ItemStack.EMPTY);
        int toolSlot=-1, materials=0;
        for (int i=0;i<list.size();i++) {
            var ingredient=list.get(i);
            if (ingredient.isEmpty()) continue;
            int dest=i/width*3+i%width;
            var options=ingredient.getItems();
            if (options.length==0) return null;
            var choice=options[0];
            for (var s:options) if (id(s).startsWith("gtceu:") && s.isDamageableItem() && s.hasCraftingRemainingItem()) {
                choice=s;
                if (id(s).contains(":iron_") || id(s).contains(":steel_")) break;
            }
            if (choice.isEmpty() || !ingredient.test(choice) || choice.is(entry.output().getItem())) return null;
            if (choice.isDamageableItem()) {
                if (toolSlot!=-1 || !id(choice).startsWith("gtceu:")) return null;
                toolSlot=dest;
            } else materials++;
            inputs.set(dest,choice.copyWithCount(1));
        }
        if (toolSlot<0 || materials==0) return null;
        var tool=inputs.get(toolSlot);
        int prior=tool.getDamageValue();
        var copy=NonNullList.withSize(9,ItemStack.EMPTY);
        for (int i=0;i<9;i++) copy.set(i,inputs.get(i).copy());
        var grid=new TransientCraftingContainer(p.inventoryMenu,3,3,copy);
        if (!recipe.matches(grid,p.level())) return null;
        var selected=p.level().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,p.level());
        if (selected.isEmpty() || !selected.get().getId().equals(recipe.getId())) return null;
        var result=recipe.assemble(grid,p.level().registryAccess());
        if (!result.is(entry.output().getItem()) || result.isEmpty()) return null;
        var remains=recipe.getRemainingItems(grid);
        for (int i=0;i<9;i++) if (i!=toolSlot && !remains.get(i).isEmpty()) return null;
        var after=remains.get(toolSlot);
        if (!after.is(tool.getItem()) || after.getCount()!=1 || after.getDamageValue()<=prior) return null;
        p.getInventory().clearContent();
        for (var in:inputs) if (!in.isEmpty()) p.getInventory().add(in.copy());
        var expected=Map.of(id(tool),1,id(result),result.getCount());
        return new DurableFixture(recipe.getId().toString(),id(result),result.getCount(),id(tool),prior,expected);
    }
    int verify(ServerPlayer p) {
        var actual=contents(p);
        if (!expected.equals(actual)) throw new IllegalStateException("inventory mismatch "+actual+" expected "+expected);
        var stack=p.getInventory().items.stream().filter(s->id(s).equals(tool)).findFirst().orElseThrow();
        if (stack.getDamageValue()<=damage || stack.getDamageValue()>=stack.getMaxDamage())
            throw new IllegalStateException("invalid damage delta");
        return stack.getDamageValue();
    }
}
