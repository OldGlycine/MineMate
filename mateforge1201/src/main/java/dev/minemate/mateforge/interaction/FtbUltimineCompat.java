package dev.minemate.mateforge.interaction;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;

/**
 * Optional, zero-dependency reflection bridge for FTB Ultimine (1.20.1).
 *
 * When FTB Ultimine is installed on the server, allows MateBot to legitimately activate vein-mining
 * using FTB Ultimine's own server-side checks (hunger, tool durability, XP cost, max blocks, tags).
 * Gracefully no-ops when FTB Ultimine is absent.
 */
public final class FtbUltimineCompat {
    private static final Logger LOG = LogUtils.getLogger();
    private static volatile boolean initialized;
    private static volatile boolean available;
    private static Field instanceField;
    private static Method canUltimineMethod;
    private static Method getOrCreateDataMethod;
    private static Method setPressedMethod;
    private static Method clearCacheMethod;
    private static Method cachedPositionsMethod;

    private FtbUltimineCompat() {}

    private static void ensureInit() {
        if (initialized) return;
        synchronized (FtbUltimineCompat.class) {
            if (initialized) return;
            try {
                Class<?> modCls = Class.forName("dev.ftb.mods.ftbultimine.FTBUltimine");
                Class<?> dataCls = Class.forName("dev.ftb.mods.ftbultimine.FTBUltiminePlayerData");
                instanceField = modCls.getField("instance");
                canUltimineMethod = modCls.getMethod("canUltimine", Player.class);
                getOrCreateDataMethod = modCls.getMethod("getOrCreatePlayerData", Player.class);
                setPressedMethod = dataCls.getMethod("setPressed", boolean.class);
                clearCacheMethod = dataCls.getMethod("clearCache");
                cachedPositionsMethod = dataCls.getMethod("cachedPositions");
                available = true;
                LOG.info("MateForge optional FTB Ultimine bridge enabled");
            } catch (Throwable ignored) {
                available = false;
            } finally {
                initialized = true;
            }
        }
    }

    public static boolean isAvailable() {
        ensureInit();
        return available;
    }

    /** Activate FTB Ultimine key-pressed state for the player if installed & allowed. Returns true if activated. */
    public static boolean begin(ServerPlayer player) {
        ensureInit();
        if (!available || player == null) return false;
        try {
            Object inst = instanceField.get(null);
            if (inst == null) return false;
            Object ok = canUltimineMethod.invoke(inst, player);
            if (!(ok instanceof Boolean b) || !b) return false;
            Object data = getOrCreateDataMethod.invoke(inst, player);
            if (data == null) return false;
            clearCacheMethod.invoke(data);
            setPressedMethod.invoke(data, true);
            return true;
        } catch (Throwable ex) {
            LOG.debug("FTB Ultimine begin failed: {}", ex.toString());
            return false;
        }
    }

    /**
     * Release FTB Ultimine key-pressed state and return the positions that were cached during the harvest
     * (empty list if none/unavailable). Never sends client packets over dummy connections.
     */
    @SuppressWarnings("unchecked")
    public static List<BlockPos> end(ServerPlayer player) {
        ensureInit();
        if (!available || player == null) return List.of();
        try {
            Object inst = instanceField.get(null);
            if (inst == null) return List.of();
            Object data = getOrCreateDataMethod.invoke(inst, player);
            if (data == null) return List.of();
            List<BlockPos> snapshot = List.of();
            Object raw = cachedPositionsMethod.invoke(data);
            if (raw instanceof Collection<?> col && !col.isEmpty()) {
                snapshot = col.stream()
                    .filter(BlockPos.class::isInstance)
                    .map(BlockPos.class::cast)
                    .toList();
            }
            setPressedMethod.invoke(data, false);
            clearCacheMethod.invoke(data);
            return snapshot;
        } catch (Throwable ex) {
            LOG.debug("FTB Ultimine end failed: {}", ex.toString());
            return List.of();
        }
    }
}
