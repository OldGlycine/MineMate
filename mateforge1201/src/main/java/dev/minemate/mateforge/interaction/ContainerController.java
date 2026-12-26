package dev.minemate.mateforge.interaction;

import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.movement.NavigationService;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.ForgeHooks;
import java.util.*;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class ContainerController implements Skill {
    private final ControlTarget bot;
    private final ServerPlayer p;
    private final NavigationService nav;
    private final MateTask task;
    private final boolean smelt;
    private final String item;
    private final int wanted;
    private BlockPos at;
    private boolean placed;
    private MenuAccess access;
    private MiningController recovery;
    private ItemStack product;
    private int output, idle;

    public ContainerController(ControlTarget bot,MateTask task,NavigationService nav) {
        this.bot=bot; p=bot.player(); this.task=task; this.nav=nav;
        smelt=task.tool.equals("smelt_item");
        item=full(task.str("item",""));
        if (item.equals("minecraft:")) throw new IllegalArgumentException("missing_item");
        wanted=smelt?task.count(1):Integer.parseInt(task.str("count","-1"));
    }
    private Object chest() {
        if (!(access.menu instanceof ChestMenu)) throw new IllegalStateException("not_a_chest");
        boolean store=task.tool.equals("store_in_chest");
        int moved=access.transfer(s -> access.playerSlot(s)==store,s -> access.playerSlot(s)!=store,
            stack->id(stack).equals(item),wanted<0?Integer.MAX_VALUE:wanted);
        if (moved==0 || wanted>0 && moved!=wanted) throw new IllegalStateException("partial_transfer:"+moved);
        return Map.of("moved",moved,"item",item);
    }
    private void fuel() {
        for (int kind=0;kind<2;kind++) for (var s:access.menu.slots) {
            var stack=s.getItem();
            if (!access.playerSlot(s) || stack.isEmpty()) continue;
            if ((kind==0 ? stack.is(Items.COAL) || stack.is(Items.CHARCOAL) : stack.is(ItemTags.PLANKS))
                && ForgeHooks.getBurnTime(stack,RecipeType.SMELTING)>0) {
                access.move(s.index,1,1);
                return;
            }
        }
        throw new IllegalStateException("missing_fuel");
    }
    private Object result() { return Map.of("item",shortName(product),"smelted",output,"recovered",placed); }
    public Object tick() {
        if (recovery!=null) return recovery.tick()==null ? null : result();
        if (at==null) {
            if (smelt) {
                var input=p.getInventory().items.stream().filter(s->id(s).equals(item)).findFirst().orElseThrow();
                var container=new SimpleContainer(input.copyWithCount(1));
                var recipe=p.level().getRecipeManager().getRecipeFor(RecipeType.SMELTING,container,p.level())
                    .orElseThrow(()->new IllegalStateException("no_smelting_recipe"));
                product=recipe.assemble(container,p.level().registryAccess());
                if (product.isEmpty() || count(p,item)<wanted) throw new IllegalStateException("missing_input");
            }
            at=BlockInteraction.find(p,8,s->smelt?s.is(Blocks.FURNACE):s.is(Blocks.CHEST)||s.is(Blocks.TRAPPED_CHEST));
            if (at==null && smelt) {
                at=BlockInteraction.place(bot,"furnace",null);
                placed=true;
            }
            if (at==null) throw new IllegalStateException("no_chest");
        }
        if (access==null) {
            if (!nav.reachBlock(at,3)) return null;
            task.target(at,0);
            task.stage("open");
            BlockInteraction.use(bot,at,Direction.UP,false);
            access=new MenuAccess(p);
            if (!smelt) return chest();
            if (!(access.menu instanceof AbstractFurnaceMenu) || access.menu.getSlot(0).hasItem() ||
                 access.menu.getSlot(2).hasItem()) throw new IllegalStateException("furnace_busy");
            if (access.transfer(access::playerSlot,s->s.index==0,s->id(s).equals(item),wanted)!=wanted)
                throw new IllegalStateException("missing_input");
        }
        access.valid();
        task.stage("smelt");
        var furnace=(AbstractFurnaceMenu)access.menu;
        if (furnace.getSlot(2).hasItem()) {
            var stack=furnace.getSlot(2).getItem();
            if (!stack.is(product.getItem())) throw new IllegalStateException("wrong_output");
            output+=stack.getCount();
            access.take(2);
            idle=0;
        }
        if (++idle>2400) throw new IllegalStateException("furnace_stalled");
        if (output<wanted*product.getCount()) {
            if (!furnace.isLit() && !furnace.getSlot(1).hasItem()) fuel();
            task.progress=(output/(double)product.getCount()+furnace.getBurnProgress()/24d)/wanted;
            task.target(at,task.progress);
            return null;
        }
        if (placed && furnace.getSlot(1).hasItem()) access.take(1);
        access.close();
        if (!placed) return result();
        if (!p.level().getBlockState(at).is(Blocks.FURNACE)) throw new IllegalStateException("furnace_changed");
        recovery=new MiningController(bot,task,nav,at);
        return null;
    }
    public void close() {
        if (recovery!=null) recovery.close();
        if (access!=null) access.close();
    }
}
