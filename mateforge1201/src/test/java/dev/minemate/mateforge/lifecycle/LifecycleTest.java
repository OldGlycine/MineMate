package dev.minemate.mateforge.lifecycle;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static dev.minemate.mateforge.lifecycle.MateSession.State.*;

public class LifecycleTest {
    @Test void tickCostsExcludeOnlyNativeTimeAndWarmup() {
        var times = new MateSession.Timings();
        for (int i = 0; i < 40; i++) times.record(10_000_000, 9_500_000);
        assertFalse(times.snapshot().withinBudget());
        times.record(2_000_000, 1_500_000);
        var sample = times.snapshot();
        assertEquals(41, sample.samples());
        assertEquals(0.5, sample.avgControlTickMs());
        assertEquals(402.0 / 41, sample.avgTotalTickMs());
        assertEquals(2.0, sample.steadyTotalTickMs());
        assertTrue(sample.withinBudget());
        times.record(3_000_000, 2_500_000);
        assertFalse(times.snapshot().withinBudget());
        assertFalse(new MateSession.Metrics(1, 2, 2, 41).withinBudget());
    }

    @Test void stableIdentity() {
        var owner = UUID.randomUUID();
        var store = new MateIdentityStore();
        var a = store.resolve("Alice",owner);
        assertEquals(a,store.resolve("ALICE",UUID.randomUUID()));
        assertEquals(a.uuid(),new MateIdentityStore().resolve("alice",owner).uuid());
        assertNotEquals(a.uuid(),store.resolve("Bob",owner).uuid());
        assertThrows(IllegalArgumentException.class,() -> store.resolve("../",owner));
    }

    @Test void savedDataRoundTrip() {
        var store = new MateIdentityStore();
        var id = store.resolve("Mate", UUID.randomUUID());
        var nbt = store.save(new CompoundTag());
        assertEquals(Set.of("bots"),nbt.getAllKeys());
        assertEquals(id,MateIdentityStore.load(nbt).resolve("mate",UUID.randomUUID()));
    }

    @Test void stateMachine() {
        var live = SPAWNING.next(ACTIVE).next(DEAD).next(RESPAWNING).next(ACTIVE);
        assertEquals(OFFLINE,live.next(DESPAWNING).next(OFFLINE));
        assertThrows(IllegalStateException.class,() -> DEAD.next(ACTIVE));
        assertThrows(IllegalStateException.class,() -> OFFLINE.next(ACTIVE));
    }

    @Test void asynchronousTeleportAckAndCallback() {
        var out = new MateConnection.Outbox();
        var callbacks = new AtomicInteger();
        var ids = new ArrayList<Integer>();
        for (int id: List.of(8,9)) {
            out.consume(new ClientboundPlayerPositionPacket(0,0,0,0,0,Set.of(),id),
                PacketSendListener.thenRun(callbacks::incrementAndGet), 42);
        }
        assertEquals(2,callbacks.get());
        out.drain(42,ids::add);
        assertTrue(ids.isEmpty());
        out.drain(43,ids::add);
        out.drain(44,ids::add);
        assertEquals(List.of(8,9),ids);
    }

    @Test void embeddedChannelContext() {
        var conn = new MateConnection(() -> 1);
        try {
            assertTrue(conn.isConnected());
            assertTrue(conn.getRemoteAddress() instanceof java.net.InetSocketAddress);
            assertSame(conn, conn.channel().pipeline().get("packet_handler"));
            assertEquals("FML3",conn.channel().attr(io.netty.util.AttributeKey.valueOf("fml:netversion")).get());
            for (int i=0;i<1000;i++)
                conn.send(new ClientboundPlayerPositionPacket(0,0,0,0,0,Set.of(),i));
            assertEquals(1000,conn.pending());
            assertEquals(0,conn.queued());
        } finally { conn.finish(); }
        assertFalse(conn.isConnected());
        assertEquals(0,conn.pending());
    }

    @Test void callbackErrorIsObservableOnTick() {
        var out = new MateConnection.Outbox();
        out.consume(new ClientboundPlayerPositionPacket(0,0,0,0,0,Set.of(),1),
            PacketSendListener.thenRun(() -> { throw new IllegalStateException("callback"); }),1);
        assertThrows(IllegalStateException.class,() -> out.drain(2, i -> {}));
    }
}
