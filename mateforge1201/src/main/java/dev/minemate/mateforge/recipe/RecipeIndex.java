package dev.minemate.mateforge.recipe;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.tags.ItemTags;
import java.util.*;
import static dev.minemate.mateforge.interaction.ItemsAccess.*;

public final class RecipeIndex {
    public static RecipeIndex current=new RecipeIndex();
    public record Entry(Recipe<?> recipe,ItemStack output,List<Ingredient> ingredients,int side) {}
    private final Map<String,List<Entry>> outputs=new HashMap<>();
    private final Map<Item,List<Entry>> inputs=new HashMap<>();
    private final List<Entry> crafting=new ArrayList<>();
    private int smelting;
    private List<Map<String,Object>> machines=List.of();
    private record CachedInventory(List<ItemStack> items,List<String> outputs,long expires) {
        boolean matches(ServerPlayer p) {
            var current=p.getInventory().items;
            if (p.level().getGameTime()>=expires || current.size()!=items.size()) return false;
            for (int i=0;i<items.size();i++) if (!ItemStack.matches(current.get(i),items.get(i))) return false;
            return true;
        }
    }
    private final Map<ServerPlayer,CachedInventory> recent=new WeakHashMap<>();
    public List<Entry> crafting() { return Collections.unmodifiableList(crafting); }
    public static void rebuild(MinecraftServer server) {
        var index=new RecipeIndex();
        int skipped=0;
        for (var recipe:server.getRecipeManager().getRecipes()) {
            boolean craft=recipe instanceof CraftingRecipe;
            if (!craft && !(recipe instanceof SmeltingRecipe)) continue;
            try {
                var output=recipe.getResultItem(server.registryAccess());
                var ingredients=List.copyOf(recipe.getIngredients());
                if (output.isEmpty() || ingredients.isEmpty() || ingredients.size()>9) continue;
                int side=!craft?1:recipe.canCraftInDimensions(2,2)?2:3;
                var e=new Entry(recipe,output.copy(),ingredients,side);
                var keys=new HashSet<Item>();
                if (craft) for (var ingredient:ingredients) for (var stack:ingredient.getItems()) keys.add(stack.getItem());
                index.outputs.computeIfAbsent(id(output),k->new ArrayList<>()).add(e);
                if (output.is(ItemTags.PLANKS)) index.outputs.computeIfAbsent("planks",k->new ArrayList<>()).add(e);
                if (craft) {
                    index.crafting.add(e);
                    for (var key:keys) index.inputs.computeIfAbsent(key,k->new ArrayList<>()).add(e);
                } else index.smelting++;
            } catch (RuntimeException ex) {
                skipped++;
                LogUtils.getLogger().debug("Recipe unavailable {}",recipe.getId(),ex);
            }
        }
        index.machines=MachineRecipes.discover(server);
        current=index;
        LogUtils.getLogger().info("MateForge indexed {} crafting, {} smelting, {} unsupported",index.crafting.size(),index.smelting,skipped);
    }
    private List<Entry> candidates(String item) {
        if (item == null || item.isBlank()) return List.of();
        String exact = item.equals("planks") ? item : full(item);
        var direct = outputs.get(exact);
        if (direct != null && !direct.isEmpty()) return direct;
        String q = item.trim().toLowerCase(Locale.ROOT);
        var out = new ArrayList<Entry>();
        // Universal cross-mod namespace resolution: exact path match first (e.g. "flint_axe" -> "gtceu:flint_axe"), then substring!
        if (!q.contains(":")) {
            String suffix = ":" + q;
            for (var kv : outputs.entrySet()) {
                if (kv.getKey().endsWith(suffix)) out.addAll(kv.getValue());
            }
            if (!out.isEmpty()) return out;
        }
        for (var kv : outputs.entrySet()) {
            if (kv.getKey().contains(q)) {
                out.addAll(kv.getValue());
                if (out.size() >= 64) break;
            }
        }
        return out;
    }
    public Map<String,Object> search(ServerPlayer p,String item,int limit) {
        var recipes=new ArrayList<Object>();
        for (var e:candidates(item)) {
            try { recipes.add(IngredientMatcher.plan(p,e,e.side).json()); }
            catch (RuntimeException ex) { LogUtils.getLogger().debug("Unsupported recipe {}",e.recipe.getId(),ex); }
            if (recipes.size()>=Math.max(1,Math.min(32,limit))) break;
        }
        for (var machine:machines) {
            if (recipes.size()>=Math.max(1,Math.min(32,limit))) break;
            if (MachineRecipes.matches(machine,item)) recipes.add(machine);
        }
        return Map.of("ok",true,"item",item,"recipes",recipes,"craftingCount",crafting.size(),"smeltingCount",smelting);
    }
    public IngredientMatcher.Plan choose(ServerPlayer p,String item,String recipeId,boolean table) {
        for (var e:candidates(item)) {
            if (e.side==1 || !recipeId.isBlank() && !e.recipe.getId().toString().equals(recipeId)) continue;
            try {
                var plan=IngredientMatcher.plan(p,e,table?3:e.side);
                if (plan.verified()) return plan;
            } catch (RuntimeException ex) { LogUtils.getLogger().debug("Cannot match {}",e.recipe.getId(),ex); }
        }
        throw new IllegalStateException("missing_ingredients_or_recipe:"+item);
    }
    public List<String> craftable(ServerPlayer p) {
        var cached=recent.get(p);
        if (cached!=null && cached.matches(p)) return cached.outputs;
        var result=computeCraftable(p);
        recent.put(p,new CachedInventory(p.getInventory().items.stream().map(ItemStack::copy).toList(),
            result,p.level().getGameTime()+20));
        return result;
    }
    private List<String> computeCraftable(ServerPlayer p) {
        var names=new LinkedHashSet<String>();
        var seen=Collections.newSetFromMap(new IdentityHashMap<Entry,Boolean>());
        for (var s:p.getInventory().items) {
            if (s.isEmpty()) continue;
            for (var e:inputs.getOrDefault(s.getItem(),List.of())) {
                if (!seen.add(e) || names.contains(shortName(e.output))) continue;
                try {
                    if (IngredientMatcher.craftable(p,e)) names.add(shortName(e.output));
                } catch (RuntimeException ignored) { /* Nonstandard grid or ingredient. */ }
                if (names.size()==24) return List.copyOf(names);
            }
        }
        return List.copyOf(names);
    }
}
