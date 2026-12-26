package dev.minemate.mateforge.recipe;

import java.util.*;
import java.lang.reflect.Array;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraftforge.fluids.FluidStack;
import static dev.minemate.mateforge.interaction.ItemsAccess.id;

/** Read-only structural adapters. No optional mod is linked or recipe sent to a grid planner. */
final class MachineRecipes {
    private MachineRecipes() {}
    static Object read(Object value,String... names) {
        if (value==null) return null;
        for (String name:names) {
            try { return value.getClass().getMethod(name).invoke(value); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
            try { return value.getClass().getField(name).get(value); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        }
        return null;
    }
    static List<?> values(Object value) {
        if (value instanceof Map<?,?> map) return new ArrayList<>(map.values());
        if (value instanceof Collection<?> list) return new ArrayList<>(list);
        if (value!=null && value.getClass().isArray()) {
            var list=new ArrayList<Object>();
            for (int i=0;i<Array.getLength(value);i++) list.add(Array.get(value,i));
            return list;
        }
        return List.of();
    }
    static long amount(Object value,long fallback) {
        Object n=read(value,"getAmount","amount","getCount","count");
        return n instanceof Number num ? num.longValue() : fallback;
    }
    static List<Map<String,Object>> contents(Object source,boolean fluid) {
        var rows=new ArrayList<Map<String,Object>>();
        for (Object wrapper:values(source)) {
            Object inner=read(wrapper,"getContent","content","inner");
            if (inner==null) inner=wrapper;
            Object options=inner;
            // Sized and wrapped ingredients expose quantity separately from their alternatives.
            for (int depth=0;depth<4;depth++) {
                Object next=read(options,fluid?"getStacks":"getItems");
                if (next!=null) { options=next; break; }
                next=read(options,"getIngredient","ingredient","inner");
                if (next==null || next==options) break;
                options=next;
            }
            if (options instanceof Ingredient ingredient) options=ingredient.getItems();
            if (options==inner) {
                Object single=read(inner,fluid?"getFluidStack":"getInnerItemStack");
                if (single!=null) options=List.of(single);
            }
            if (options instanceof ItemStack || options instanceof FluidStack) options=List.of(options);
            var alternatives=new ArrayList<Map<String,Object>>();
            for (Object option:values(options)) {
                var entry=new LinkedHashMap<String,Object>();
                long natural;
                if (option instanceof ItemStack stack && !stack.isEmpty()) {
                    entry.put("item",id(stack)); natural=stack.getCount();
                    if (stack.hasTag()) entry.put("nbt",stack.getTag().toString());
                } else if (option instanceof FluidStack stack && !stack.isEmpty()) {
                    entry.put("fluid",BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString()); natural=stack.getAmount();
                    if (stack.hasTag()) entry.put("nbt",stack.getTag().toString());
                } else continue;
                entry.put("count",amount(wrapper,amount(inner,natural)));
                alternatives.add(entry);
            }
            if (alternatives.isEmpty()) throw new IllegalArgumentException("unsupported_recipe_content");
            var row=new LinkedHashMap<String,Object>(alternatives.get(0));
            if (alternatives.size()>1) row.put("alternatives",alternatives);
            for (String name:List.of("chance","maxChance","tierChanceBoost","boostPerTier")) {
                Object v=read(wrapper,name);
                if (v instanceof Number) row.put(name,v);
            }
            rows.add(row);
        }
        return rows;
    }
    static Object content(Object recipe,String direction,boolean fluid) {
        Object direct=read(recipe,(fluid?"fluid":"item")+direction);
        if (direct!=null) return direct;
        Object caps=read(recipe,"get"+direction,direction.toLowerCase(Locale.ROOT));
        if (!(caps instanceof Map<?,?> map)) return null;
        var result=new ArrayList<Object>();
        for (var e:map.entrySet()) {
            String kind=String.valueOf(read(e.getKey(),"name","getName"));
            if (kind.equalsIgnoreCase(fluid?"fluid":"item")) result.addAll(values(e.getValue()));
        }
        return result;
    }
    static Map<String,Object> describe(Object recipe,Object type,String recipeId) {
        Object definition=read(recipe,"definition");
        if (definition!=null) type=read(definition,"getRecipeType","recipeType");
        Object ownType=read(recipe,"getRecipeType","recipeType");
        if (ownType!=null) type=ownType;
        Object typeId=type instanceof RecipeType<?> t ? BuiltInRegistries.RECIPE_TYPE.getKey(t) : null;
        if (typeId==null) typeId=read(type,"getRegistryName","registryName");
        if (!(typeId instanceof ResourceLocation)) throw new IllegalArgumentException("missing_recipe_type");
        var output=contents(content(recipe,"Outputs",false),false);
        var input=contents(content(recipe,"Inputs",false),false);
        var fluidIn=contents(content(recipe,"Inputs",true),true);
        var fluidOut=contents(content(recipe,"Outputs",true),true);
        if (output.isEmpty() && fluidOut.isEmpty()) throw new IllegalArgumentException("empty_recipe");
        var row=new LinkedHashMap<String,Object>();
        row.put("recipe",recipeId); row.put("station",typeId.toString()); row.put("inputs",input);
        row.put("outputs",output); row.put("fluid_inputs",fluidIn); row.put("fluid_outputs",fluidOut);
        if (!output.isEmpty()) { row.put("output",output.get(0).get("item")); row.put("count",output.get(0).get("count")); }
        for (String name:List.of("duration","eut","conditions","recipeConditions","recipeExtensions","tickRecipeExtensions")) {
            Object v=read(recipe,name);
            if (v!=null) row.put(name,v instanceof Number ? v : values(v).stream().map(String::valueOf).toList());
        }
        return row;
    }
    static List<Map<String,Object>> discover(MinecraftServer server) {
        var rows=new LinkedHashMap<String,Map<String,Object>>();
        for (var recipe:server.getRecipeManager().getRecipes()) {
            if (recipe instanceof CraftingRecipe || recipe instanceof SmeltingRecipe) continue;
            String key=recipe.getId().toString();
            try {
                var reflected=describe(recipe,recipe.getType(),key);
                rows.put(key,reflected); continue;
            } catch (RuntimeException | LinkageError ignored) {}
            try {
                var output=recipe.getResultItem(server.registryAccess());
                if (output.isEmpty() || recipe.getIngredients().isEmpty()) continue;
                var row=new LinkedHashMap<String,Object>();
                row.put("recipe",key); row.put("station",BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).toString());
                row.put("inputs",contents(recipe.getIngredients(),false));
                row.put("output",id(output)); row.put("count",output.getCount());
                rows.put(key,row);
            } catch (RuntimeException | LinkageError ignored) {}
        }
        // Some registered machine types retain live definitions outside RecipeManager
        // (including versions where runtime recipes do not implement Recipe<?>).
        for (var type:BuiltInRegistries.RECIPE_TYPE) for (Object recipe:values(read(type,"getRecipes","recipes"))) {
            try {
                Object key=read(recipe,"getId","id");
                if (key!=null) rows.putIfAbsent(key.toString(),describe(recipe,type,key.toString()));
            } catch (RuntimeException | LinkageError ignored) {}
        }
        return List.copyOf(rows.values());
    }
    static boolean matches(Map<String,Object> row,String query) {
        String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return false;
        return String.valueOf(row.get("output")).toLowerCase(Locale.ROOT).contains(q)
            || String.valueOf(row.getOrDefault("outputs",List.of())).toLowerCase(Locale.ROOT).contains(q)
            || String.valueOf(row.getOrDefault("fluid_outputs",List.of())).toLowerCase(Locale.ROOT).contains(q);
    }
}
