package dev.minemate.mateforge.bridge;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

public final class DiscoveryFile implements AutoCloseable {
    private final Path path;
    private final long pid = ProcessHandle.current().pid();
    private final String token;
    private final Map<String,Object> data = new LinkedHashMap<>();

    public DiscoveryFile(Path file, int port, String token, String name) throws IOException {
        this.path = file.toAbsolutePath();
        this.token = token;
        data.put("protocol","mineflayer-mcp-v1");
        data.put("backend","forge-serverplayer");
        data.put("host","127.0.0.1");
        data.put("port",port);
        data.put("baseUrl","http://127.0.0.1:"+port);
        data.put("url",data.get("baseUrl"));
        data.put("token",token);
        data.put("pid",pid);
        data.put("minecraftVersion","1.20.1");
        data.put("allowInsecureCoding",false);
        data.put("startedAtMs",System.currentTimeMillis());
        write(name);
    }
    public static Path location() {
        var home = Path.of(System.getProperty("user.home"));
        String location = System.getenv().getOrDefault("MINEMATE_MINEFLAYER_FILE","").trim();
        if (location.isEmpty()) return home.resolve(".minemate/mineflayer.json");
        return location.startsWith("~/") ? home.resolve(location.substring(2)) : Path.of(location);
    }
    private void write(String player) throws IOException {
        data.put("player",player);
        Files.createDirectories(path.getParent());
        Path tmp = Files.createTempFile(path.getParent(),"mateforge",".tmp",
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            Files.writeString(tmp,new Gson().toJson(data));
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    private boolean owned() throws IOException {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            var obj = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            return new JsonPrimitive(pid).equals(obj.get("pid")) && new JsonPrimitive(token).equals(obj.get("token"));
        } catch (RuntimeException e) { return false; }
    }
    public void player(String name) throws IOException {
        if (!data.get("player").equals(name) && owned()) write(name);
    }
    @Override public void close() throws IOException { if (owned()) Files.deleteIfExists(path); }
}
