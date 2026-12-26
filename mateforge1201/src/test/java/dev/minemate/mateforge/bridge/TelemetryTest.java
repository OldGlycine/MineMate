package dev.minemate.mateforge.bridge;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class TelemetryTest {
    @Test void healthJson() {
        var health = MateHttpServer.health(List.of(Map.of("name","Mate")), 0.4f);
        var json = JsonParser.parseString(new Gson().toJson(health)).getAsJsonObject();
        assertTrue(json.get("ok").getAsBoolean());
        assertEquals("forge-serverplayer",json.get("backend").getAsString());
        assertEquals("0.2.1",json.get("modVersion").getAsString());
        assertEquals(0.4f,json.get("msptAvg").getAsFloat());
        assertEquals("Mate",json.getAsJsonArray("bots").get(0).getAsJsonObject().get("name").getAsString());
    }
}
