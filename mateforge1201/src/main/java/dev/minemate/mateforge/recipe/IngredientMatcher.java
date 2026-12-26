package dev.minemate.mateforge.recipe;

import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraftforge.common.crafting.IShapedRecipe;
import java.util.*;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class IngredientMatcher {
    // Augmenting paths reassign a previous tag match when a later ingredient needs its exact item.
    static int[] assign(boolean[][] allowed,int[] capacity) {
        int[] result=new int[allowed.length];
        Arrays.fill(result,-1);
        for (int i=0;i<allowed.length;i++) fit(i,allowed,capacity,result,new boolean[capacity.length]);
        return result;
    }
    private static boolean fit(int row,boolean[][] allowed,int[] capacity,int[] result,boolean[] seen) {
        for (int i=0;i<capacity.length;i++) {
            if (seen[i] || !allowed[row][i]) continue;
            seen[i]=true;
            int used=0;
            for (int slot:result) if (slot==i) used++;
            if (used<capacity[i]) { result[row]=i; return true; }
            for (int prev=0;prev<result.length;prev++) {
                if (result[prev]==i && fit(prev,allowed,capacity,result,seen)) {
                    result[row]=i;
                    return true;
                }
            }
        }
        return false;
    }
    public record Plan(RecipeIndex.Entry entry,int side,int[] slots,List<Object> missing,List<Object> tools,boolean verified) {
        public Map<String,Object> json() {
            return Map.of("recipe",entry.recipe().getId().toString(),"output",id(entry.output()),"count",entry.output().getCount(),
                "station",side==1?"furnace":side==2?"inventory":"crafting_table","missing",missing,"tools",tools,
                "confidence",verified?"verified":"candidate","verified",verified);
        }
    }

    public static Plan plan(ServerPlayer p,RecipeIndex.Entry entry,int side) {
        return evaluate(p,entry,side,true);
    }

    static boolean craftable(ServerPlayer p,RecipeIndex.Entry entry) {
        return evaluate(p,entry,entry.side(),false).verified();
    }
    private static Plan evaluate(ServerPlayer p,RecipeIndex.Entry entry,int side,boolean details) {
        var ingredients=entry.ingredients();
        var inv=p.getInventory().items;
        int width=entry.recipe() instanceof IShapedRecipe<?> shaped ? shaped.getRecipeWidth() : side;
        if (width<1 || width>side || ingredients.size()>width*side) throw new IllegalArgumentException("grid_size");
        boolean[][] allowed=new boolean[ingredients.size()][inv.size()];
        int[] capacity=new int[inv.size()];
        for (int i=0;i<inv.size();i++) {
            var stack=inv.get(i);
            if (stack.isEmpty()) continue;
            capacity[i]=stack.getCount();
            for (int j=0;j<ingredients.size();j++) allowed[j][i]=!ingredients.get(j).isEmpty() && ingredients.get(j).test(stack);
        }
        int[] sources=assign(allowed,capacity);
        if (!details) for (int i=0;i<sources.length;i++) {
            if (sources[i]<0 && !ingredients.get(i).isEmpty())
                return new Plan(entry,side,sources,List.of(),List.of(),false);
        }
        var grid=NonNullList.withSize(side*side,ItemStack.EMPTY);
        int[] slots=new int[side*side];
        Arrays.fill(slots,-1);
        var missing=new ArrayList<Object>();
        var tools=new ArrayList<Object>();
        for (int j=0;j<sources.length;j++) {
            var ingredient=ingredients.get(j);
            if (ingredient.isEmpty()) continue;
            int dest=j/width*side+j%width;
            if (sources[j]<0) {
                var options=ingredient.getItems();
                missing.add(Map.of("slot",dest,"count",1,"options",Arrays.stream(options).limit(16).map(s->id(s)).distinct().toList()));
                if (options.length>0 && options[0].isDamageableItem() && options[0].hasCraftingRemainingItem())
                    tools.add(Map.of("slot",dest,"item",id(options[0]),"available",false,"remainingDurability",0));
            } else {
                slots[dest]=sources[j];
                grid.set(dest,inv.get(sources[j]).copyWithCount(1));
            }
        }
        boolean verified=false;
        List<ItemStack> remains=List.of();
        if (missing.isEmpty() && !ingredients.isEmpty()) {
            if (entry.recipe() instanceof CraftingRecipe craft) {
                var container=new TransientCraftingContainer(p.inventoryMenu,side,side,grid);
                verified=craft.matches(container,p.level()) && craft.assemble(container,p.level().registryAccess()).is(entry.output().getItem());
                if (verified && details) remains=craft.getRemainingItems(container);
            } else if (entry.recipe() instanceof SmeltingRecipe smelt) {
                verified=smelt.matches(new net.minecraft.world.SimpleContainer(grid.get(0)),p.level());
            }
        }
        for (int i=0;details && i<grid.size();i++) {
            var stack=grid.get(i);
            if (stack.isEmpty() || !stack.isDamageableItem()) continue;
            boolean retained=i<remains.size()?remains.get(i).is(stack.getItem()):stack.hasCraftingRemainingItem();
            if (retained) tools.add(Map.of("slot",i,"item",id(stack),"available",true,
                "remainingDurability",stack.getMaxDamage()-stack.getDamageValue(),"damage",stack.getDamageValue()));
        }
        return new Plan(entry,side,slots,missing,tools,verified);
    }
}
