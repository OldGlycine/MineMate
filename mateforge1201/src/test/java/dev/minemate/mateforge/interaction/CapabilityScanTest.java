package dev.minemate.mateforge.interaction;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraftforge.energy.IEnergyStorage;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CapabilityScanTest {
    @Test void nullThenSixDirectionsByIdentityBeforeCompression() {
        var first=new String("equal");
        var other=new String("equal");
        var visited=new ArrayList<String>();
        var calls=new AtomicInteger();
        var rows=CapabilityScan.scan(face -> {
            visited.add(face);
            return face.equals("UP") ? other : first;
        },h -> Map.of("size",calls.incrementAndGet()));
        assertEquals(List.of("null","DOWN","UP","NORTH","SOUTH","WEST","EAST"),visited);
        assertEquals(2,calls.get());
        assertEquals(List.of("null","DOWN","NORTH","SOUTH","WEST","EAST"),rows.get(0).get("faces"));
        assertEquals(List.of("UP"),rows.get(1).get("faces"));
        assertEquals(1,rows.get(1).get("ref"));
    }
    @Test void oneBrokenFaceOrHandlerLeavesOtherFacesReadable() {
        var rows=CapabilityScan.scan(face -> switch(face) {
            case "WEST" -> throw new IllegalArgumentException();
            case "SOUTH","EAST" -> face;
            default -> null;
        },h -> {
            if (h.equals("SOUTH")) throw new NoClassDefFoundError();
            return Map.of("stored",42);
        });
        assertEquals(3,rows.size());
        assertEquals("capability_read_failed",rows.get(0).get("error"));
        assertEquals("capability_query_failed",rows.get(1).get("error"));
        assertEquals(42,rows.get(2).get("stored"));
    }
    @Test void fluidTupleAndReadOnlyEnergy() {
        assertEquals(List.of(2,"test:fluid",125,1000),CapabilityScan.tank(2,"test:fluid",125,1000));
        var energy=CapabilityScan.energy(new IEnergyStorage() {
            public int receiveEnergy(int n,boolean simulate) { return fail(); }
            public int extractEnergy(int n,boolean simulate) { return fail(); }
            public int getEnergyStored() { return 90; }
            public int getMaxEnergyStored() { return 200; }
            public boolean canReceive() { return true; }
            public boolean canExtract() { return false; }
        });
        assertEquals(Map.of("stored",90,"capacity",200,"receive",true,"extract",false),energy);
    }
}
