package dev.minemate.mateforge.lifecycle;

import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.network.*;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraftforge.network.NetworkConstants;
import java.net.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

public final class MateConnection extends Connection {
    private final EmbeddedChannel embedded;
    private final Outbox outbox;
    private final IntSupplier tick;

    public MateConnection(IntSupplier tick) {
        super(PacketFlow.SERVERBOUND);
        this.tick = tick;
        outbox = new Outbox();
        embedded = new EmbeddedChannel(new ChannelInitializer<EmbeddedChannel>() {
            @Override protected void initChannel(EmbeddedChannel ch) {
                ch.attr(AttributeKey.<String>valueOf("fml:netversion")).set(NetworkConstants.NETVERSION);
                ch.pipeline().addLast("packet_handler", MateConnection.this);
            }
        }) {
            @Override protected SocketAddress remoteAddress0() {
                return new InetSocketAddress("127.0.0.1", 25680);
            }
        };
        setProtocol(ConnectionProtocol.PLAY);
        embedded.runPendingTasks();
        embedded.checkException();
    }

    @Override public void send(Packet<?> packet, PacketSendListener listener) {
        outbox.consume(packet, listener, tick.getAsInt());
    }

    static final class Outbox {
        record Ack(int at, int id) {}
        final ConcurrentLinkedQueue<Ack> pending = new ConcurrentLinkedQueue<>();
        volatile RuntimeException callbackError;

        void consume(Packet<?> packet, PacketSendListener listener, int now) {
            try {
                if (packet instanceof ClientboundPlayerPositionPacket p)
                    pending.add(new Ack(now + 1, p.getId()));
                if (listener != null) listener.onSuccess();
            } catch (RuntimeException error) {
                callbackError = error;
            } finally {
                // Only consume the packet's own reference. Custom payloads can be
                // shared by a broadcast. getData() would allocate an extra copy.
                ReferenceCountUtil.release(packet);
            }
        }

        void drain(int now, IntConsumer handler) {
            if (callbackError != null) throw callbackError;
            for (Ack a; (a = pending.peek()) != null && now - a.at() >= 0;) {
                pending.remove();
                handler.accept(a.id());
            }
        }
    }

    void accept(ServerGamePacketListenerImpl listener) {
        embedded.runPendingTasks();
        embedded.checkException();
        outbox.drain(tick.getAsInt(), id ->
            listener.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(id)));
    }

    public int pending() { return outbox.pending.size(); }
    public int queued() { return embedded.inboundMessages().size() + embedded.outboundMessages().size(); }
    void finish() {
        outbox.pending.clear();
        embedded.finishAndReleaseAll();
    }
}
