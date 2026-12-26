package dev.minemate.mateforge.lifecycle;

import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class MateIdentityStore extends SavedData {
    public record Identity(UUID uuid, String name, UUID ownerUuid, boolean autoSpawn) {}
    private final Map<String, Identity> identities = new LinkedHashMap<>();

    public static MateIdentityStore get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
            MateIdentityStore::load, MateIdentityStore::new, "minemate_bots");
    }

    static String key(String name) {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) throw new IllegalArgumentException("Invalid name");
        return name.toLowerCase(Locale.ROOT);
    }

    public Identity resolve(String name, UUID owner) {
        return identities.computeIfAbsent(key(name), k -> {
            setDirty();
            return new Identity(UUID.nameUUIDFromBytes(("MateForge:" + k).getBytes(StandardCharsets.UTF_8)),
                name, owner, false);
        });
    }

    public Collection<Identity> all() { return List.copyOf(identities.values()); }

    static MateIdentityStore load(CompoundTag root) {
        var data = new MateIdentityStore();
        for (Tag entry : root.getList("bots", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag)entry;
            String name = tag.getString("name");
            data.identities.put(key(name), new Identity(tag.getUUID("uuid"), name,
                tag.getUUID("ownerUuid"), tag.getBoolean("autoSpawn")));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        ListTag entries = new ListTag();
        for (Identity id : all()) {
            CompoundTag t = new CompoundTag();
            t.putUUID("uuid", id.uuid());
            t.putString("name", id.name());
            t.putUUID("ownerUuid", id.ownerUuid());
            t.putBoolean("autoSpawn", id.autoSpawn());
            entries.add(t);
        }
        root.put("bots", entries);
        return root;
    }
}
