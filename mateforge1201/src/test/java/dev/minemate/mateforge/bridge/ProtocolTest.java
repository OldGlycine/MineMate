package dev.minemate.mateforge.bridge;

import com.google.gson.JsonParser;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProtocolTest {
    @Test void discoveryDoesNotDeleteReplacement(@TempDir Path dir) throws Exception {
        var path=dir.resolve("mineflayer.json");
        var first=new DiscoveryFile(path,25680,"old","one");
        assertEquals("rw-------",PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
        var second=new DiscoveryFile(path,25681,"new","two");
        first.player("stale");
        first.close();
        var obj=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertEquals("two",obj.get("player").getAsString());
        assertEquals("http://127.0.0.1:25681",obj.get("baseUrl").getAsString());
        assertEquals("mineflayer-mcp-v1",obj.get("protocol").getAsString());
        assertFalse(obj.get("allowInsecureCoding").getAsBoolean());
        second.close();
        assertFalse(Files.exists(path));
    }
    @Test void discoveryChecksPid(@TempDir Path dir) throws Exception {
        var path=dir.resolve("mineflayer.json");
        var file=new DiscoveryFile(path,25680,"abc","Mate");
        Files.writeString(path,"{\"token\":\"abc\",\"pid\":-1}");
        file.close();
        assertTrue(Files.exists(path));
    }
    @Test void boundedEventsAndChat() {
        var events=new EventStream();
        for (int i=0;i<64;i++) events.emit("task_started",Map.of("task_id","t_"+i));
        assertEquals(12,events.recent().size());
        var previous=events.recent();
        events.chat("Mate","你好",true);
        assertEquals("你好",events.lastChat);
        assertNotEquals(previous,events.recent());
    }
    @Test void aliases() {
        assertEquals("tp_to_player",MateHttpServer.canonical("tp"));
        assertEquals("tp_to_player",MateHttpServer.canonical("teleport_to_player"));
        assertEquals("mine_block",MateHttpServer.canonical("collect_block"));
        assertEquals("go_to",MateHttpServer.canonical("goto"));
        assertEquals("attack_nearest",MateHttpServer.canonical("attack"));
        assertEquals("inspect_block",MateHttpServer.canonical("inspect_block"));
    }
    @Test void nearbyPlantsRemainVisible() {
        for (String plant : List.of("grass","tall_grass","fern","large_fern"))
            assertTrue(StateSnapshot.visibleNearby(false,"minecraft:"+plant));
        assertFalse(StateSnapshot.visibleNearby(true,"minecraft:cave_air"));
        assertFalse(StateSnapshot.visibleNearby(false,"minecraft:bedrock"));
    }
    @Test void chatDefaultsToMateAndResolvesOnlineHost() {
        var online=Map.of("host","Host");
        assertEquals("Mate",MateHttpServer.chatSender("  ","Mate",name -> fail(),p -> fail()));
        var sender=MateHttpServer.chatSender(" host ","Mate",online::get,p -> true);
        assertEquals("Host",sender);
        var events=new EventStream();
        events.chat(sender,"优先主线",false);
        var event=(Map<?,?>)events.recent().get(0);
        assertEquals("Host",event.get("sender"));
        assertEquals(false,event.get("self"));
    }
    @Test void explicitChatSenderRejectsOfflineAndFakePlayers() {
        var online=Map.of("Mate","Mate","OtherBot","OtherBot");
        for (String name : List.of("Missing","Mate","OtherBot"))
            assertThrows(IllegalArgumentException.class,() ->
                MateHttpServer.chatSender(name,"Mate",online::get,p -> !p.equals("OtherBot")));
    }
}
