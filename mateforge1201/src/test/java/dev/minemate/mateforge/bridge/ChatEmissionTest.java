package dev.minemate.mateforge.bridge;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatEmissionTest {
    @Test void silentChatStillBroadcastsOnceAndCannotEcho() {
        var events=new EventStream();
        var sends=new AtomicInteger();
        var args=new JsonObject();
        args.addProperty("emit_event",false);
        MateHttpServer.broadcast(args,sends::incrementAndGet,() -> events.chat("host","quiet",true));
        assertEquals(1,sends.get());
        assertEquals("",events.lastChat);
        assertTrue(events.recent().isEmpty());
        MateHttpServer.broadcast(new JsonObject(),sends::incrementAndGet,() -> events.chat("host","normal",true));
        assertEquals(2,sends.get());
        assertEquals("normal",events.lastChat);
        assertEquals(1,events.recent().size());
    }
    @Test void invalidFlagFailsBeforeBroadcast() {
        var args=new JsonObject();
        args.addProperty("emit_event","false");
        assertThrows(IllegalArgumentException.class,() -> MateHttpServer.broadcast(args,() -> fail(),() -> fail()));
    }
}
