package dev.minemate.mateforge.recipe;

import dev.minemate.mateforge.control.ControlTarget;
import dev.minemate.mateforge.interaction.*;
import dev.minemate.mateforge.movement.NavigationService;
import dev.minemate.mateforge.task.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.*;
import net.minecraft.world.level.block.Blocks;
import java.util.*;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class CraftingExecutor implements Skill {
    private final ControlTarget bot;
    private final ServerPlayer p;
    private final MateTask task;
    private final NavigationService nav;
    private final String item,recipe;
    private final int wanted;
    private int crafted;
    private BlockPos table;
    private boolean placed;
    private MiningController recovery;
    private MenuAccess access;

    public CraftingExecutor(ControlTarget bot,MateTask task,NavigationService nav) {
        this.bot=bot; this.task=task; this.nav=nav; p=bot.player();
        item=task.str("item","");
        recipe=task.str("recipe_id","");
        wanted=task.count(1);
    }
    // FastWorkbench batches both grids at server tick END (configurable up to 100 ticks).
    static final class Pending {
        final String recipe,expected;
        final int size;
        final boolean bootstrap;
        private int waited;

        Pending(String recipe,String expected,int size,boolean bootstrap) {
            this.recipe=recipe;
            this.expected=expected;
            this.size=size;
            this.bootstrap=bootstrap;
        }
        boolean ready(String actual,int count) {
            if (count==0 && waited++<101) return false;
            if (count==0 || !expected.equals(actual))
                throw new IllegalStateException("result_mismatch:"+recipe+" got="+actual+"x"+count);
            return true;
        }
    }
    private Pending pending;

    private Object fill(IngredientMatcher.Plan plan,boolean bootstrap) {
        int size=plan.slots().length;
        var menu=access.menu;
        if (!(menu instanceof RecipeBookMenu<?> book) || book.getGridWidth()!=plan.side()
            || book.getGridHeight()!=plan.side() || book.getResultSlotIndex()!=0)
            throw new IllegalStateException("wrong_crafting_grid");
        for (int i=1;i<=size;i++) if (menu.getSlot(i).hasItem()) throw new IllegalStateException("grid_busy");
        pending=new Pending(plan.entry().recipe().getId().toString(),id(plan.entry().output()),size,bootstrap);
        // InventoryMenu and CraftingMenu both put the row-major grid immediately after result 0.
        for (int i=0;i<size;i++) {
            int source=plan.slots()[i];
            if (source>=0) access.move(access.inventory(source),i+1,1);
        }
        menu.slotsChanged(menu.getSlot(1).container);
        return collect();
    }
    private Object result() { return Map.of("item",item,"crafted",crafted,"recovered",placed); }
    public Object tick() {
        if (recovery!=null) return recovery.tick()==null ? null : result();
        // Ingredients are in the menu now. Replanning would see a depleted inventory.
        if (pending!=null) return collect();
        var index=RecipeIndex.current;
        var plan=index.choose(p,item,recipe,Boolean.parseBoolean(task.str("force_table","false")) || table!=null);
        if (access==null) {
            MenuAccess.prepareOpen(bot);
            if (plan.side()==3) {
                if (table==null) table=BlockInteraction.find(p,8,s->s.is(Blocks.CRAFTING_TABLE));
                if (table==null) {
                    if (count(p,"crafting_table")==0) {
                        task.stage("craft_table");
                        var bootstrap=index.choose(p,"crafting_table","",false);
                        if (bootstrap.side()!=2) throw new IllegalStateException("table_required");
                        access=new MenuAccess(p);
                        return fill(bootstrap,true);
                    }
                    table=BlockInteraction.place(bot,"crafting_table",null);
                    placed=true;
                }
                task.target(table,0);
                if (!nav.reachBlock(table,3)) return null;
                BlockInteraction.use(bot,table,Direction.UP,false);
                if (!(p.containerMenu instanceof CraftingMenu)) throw new IllegalStateException("table_open_failed");
                // Placement can swap hotbar and inventory slots. Match the post-placement inventory.
                plan=index.choose(p,item,recipe,true);
            }
            access=new MenuAccess(p);
        }
        access.valid();
        task.stage(plan.side()==3?"craft_3x3":"craft_2x2");
        return fill(plan,false);
    }
    private Object collect() {
        access.valid();
        var out=access.menu.getSlot(0).getItem();
        int amount=out.getCount();
        if (!pending.ready(id(out),amount)) return null;
        access.take(0);
        boolean bootstrap=pending.bootstrap;
        clearPending();
        if (bootstrap) {
            access.close();
            access=null;
            return null;
        }
        crafted+=amount;
        task.progress=Math.min(1,(double)crafted/wanted);
        if (crafted<wanted) return null;
        access.close();
        access=null;
        if (!placed) return result();
        if (!p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE)) throw new IllegalStateException("table_changed");
        recovery=new MiningController(bot,task,nav,table);
        return null;
    }
    private void clearPending() {
        if (pending==null) return;
        int size=pending.size;
        pending=null;
        if (access.menu==p.containerMenu && access.menu.getCarried().isEmpty()) access.clearGrid(size);
    }
    public void close() {
        if (recovery!=null) recovery.close();
        if (access!=null) {
            try { clearPending(); }
            finally { access.close(); }
        }
    }
}
