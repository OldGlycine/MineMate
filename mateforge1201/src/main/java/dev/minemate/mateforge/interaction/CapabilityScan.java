package dev.minemate.mateforge.interaction;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.*;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;
import java.util.*;
import java.util.function.*;

final class CapabilityScan {
    static final int MAX_SLOTS=128, MAX_TANKS=32;
    static final List<String> FACES=List.of("null","DOWN","UP","NORTH","SOUTH","WEST","EAST");

    private static final class Entry<T> {
        final T handler;
        final List<String> faces=new ArrayList<>();
        Entry(T handler) { this.handler=handler; }
    }
    static <T> List<Map<String,Object>> scan(Function<String,T> query,Function<T,Map<String,?>> describe) {
        return scan(query,(h,unsided) -> describe.apply(h));
    }
    private static <T> List<Map<String,Object>> scan(Function<String,T> query,BiFunction<T,Boolean,Map<String,?>> describe) {
        var seen=new IdentityHashMap<T,Entry<T>>();
        var entries=new ArrayList<Entry<T>>();
        for (String face:FACES) {
            Entry<T> entry;
            try {
                T handler=query.apply(face);
                if (handler==null) continue;
                entry=seen.computeIfAbsent(handler,h -> {
                    var e=new Entry<>(h);
                    entries.add(e);
                    return e;
                });
            } catch (RuntimeException | LinkageError ex) {
                entry=new Entry<>(null);
                entries.add(entry);
            }
            entry.faces.add(face);
        }
        var rows=new ArrayList<Map<String,Object>>();
        for (var entry:entries) {
            var row=new LinkedHashMap<String,Object>();
            row.put("ref",rows.size());
            row.put("faces",entry.faces);
            if (entry.handler==null) row.put("error","capability_query_failed");
            else try { row.putAll(describe.apply(entry.handler,entry.faces.contains("null"))); }
            catch (RuntimeException | LinkageError ex) { row.put("error","capability_read_failed"); }
            rows.add(row);
        }
        return rows;
    }
    private static <T> List<Map<String,Object>> scan(BlockEntity entity,Capability<T> cap,
                                                     BiFunction<T,Boolean,Map<String,?>> describe) {
        if (entity==null) return List.of();
        return scan(face -> entity.getCapability(cap,face.equals("null") ? null : Direction.valueOf(face))
            .resolve().orElse(null),describe);
    }
    private static Map<String,?> items(IItemHandler h,List<Object> legacy) {
        int size=h.getSlots();
        var items=new ArrayList<List<?>>();
        for (int i=0;i<Math.min(size,MAX_SLOTS);i++) {
            var s=h.getStackInSlot(i);
            if (!s.isEmpty()) {
                items.add(List.of(i,ItemsAccess.id(s),s.getCount()));
                if (legacy!=null) BlockInteraction.slot(legacy,i,s);
            }
        }
        return Map.of("size",size,"items",items,"truncated",size>MAX_SLOTS);
    }
    static List<?> tank(int index,String id,int amount,int capacity) {
        return List.of(index,id,amount,capacity);
    }
    private static Map<String,?> fluids(IFluidHandler h) {
        int size=h.getTanks();
        var tanks=new ArrayList<List<?>>();
        for (int i=0;i<Math.min(MAX_TANKS,size);i++) {
            var fluid=h.getFluidInTank(i);
            tanks.add(tank(i,BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString(),
                fluid.getAmount(),h.getTankCapacity(i)));
        }
        return Map.of("tanks",tanks,"truncated",size>MAX_TANKS);
    }
    static Map<String,?> energy(IEnergyStorage h) {
        return Map.of("stored",h.getEnergyStored(),"capacity",h.getMaxEnergyStored(),
            "receive",h.canReceive(),"extract",h.canExtract());
    }
    static Map<String,List<Map<String,Object>>> inspect(BlockEntity entity,List<String> names,List<Object> legacy) {
        var item=scan(entity,ForgeCapabilities.ITEM_HANDLER,(h,unsided) -> items(h,unsided ? legacy : null));
        var fluid=scan(entity,ForgeCapabilities.FLUID_HANDLER,(h,unsided) -> fluids(h));
        var energy=scan(entity,ForgeCapabilities.ENERGY,(h,unsided) -> energy(h));
        if (item.stream().anyMatch(r -> r.containsKey("size"))) names.add("item_handler");
        if (energy.stream().anyMatch(r -> r.containsKey("stored"))) names.add("energy");
        if (fluid.stream().anyMatch(r -> r.containsKey("tanks"))) names.add("fluid_handler");
        return Map.of("item",item,"fluid",fluid,"energy",energy);
    }
}
