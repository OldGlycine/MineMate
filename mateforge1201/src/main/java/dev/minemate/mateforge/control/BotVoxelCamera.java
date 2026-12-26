package dev.minemate.mateforge.control;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Universal server-side 3D DDA raycast first-person camera fallback for MateBot.
 *
 * Provides an approximate Bot view of loaded geometry independent of distance from 1P,
 * dimension, headless mode, or client shader compatibility — with zero
 * modpack hardcoding (uses Minecraft's universal BlockState MapColor + entity AABBs).
 */
public final class BotVoxelCamera {
    private static final int MAX_STEPS = 42;
    private static final double FOV_H_RAD = Math.toRadians(82.0);

    private BotVoxelCamera() {}

    public record SceneFrame(long epoch, long capturedAtNs, int maxEdge, int qualityPct, BufferedImage image) {}

    /** World access is server-thread-only. JPEG compression is performed by the caller off-thread. */
    public static SceneFrame renderServerView(
        ServerPlayer bot,
        int maxEdge,
        float quality
    ) throws Exception {
        long epoch = BotFrameCapture.currentEpoch();
        long capturedAt = System.nanoTime();
        int edge = Math.max(160, Math.min(640, maxEdge));
        int w = Math.min(320, edge);
        int h = Math.max(90, (w * 9) / 16);
        int qPct = Math.max(25, Math.min(95, Math.round(quality * 100.0f)));

        ServerLevel level = bot.serverLevel();
        Vec3 eye = bot.getEyePosition();
        double yawRad = Math.toRadians(bot.getYHeadRot());
        double pitchRad = Math.toRadians(bot.getXRot());

        // Minecraft forward vector from (yaw, pitch)
        double cosP = Math.cos(pitchRad);
        double fx = -Math.sin(yawRad) * cosP;
        double fy = -Math.sin(pitchRad);
        double fz = Math.cos(yawRad) * cosP;

        // Right vector = normalize(cross(forward, worldUp))
        double rx = -Math.cos(yawRad);
        double rz = -Math.sin(yawRad);
        double rLen = Math.hypot(rx, rz);
        if (rLen < 1e-6) { rx = 1.0; rz = 0.0; } else { rx /= rLen; rz /= rLen; }

        // Camera Up = cross(right, forward)
        double ux = -rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy;

        double halfTanW = Math.tan(FOV_H_RAD * 0.5);
        double halfTanH = halfTanW * ((double) h / (double) w);

        // Nearby entities for crisp colored markers
        AABB scanBox = bot.getBoundingBox().inflate(36.0);
        List<Entity> nearby = level.getEntities(bot, scanBox, e -> e.isAlive() && !e.isSpectator());

        boolean isNight = level.isNight();
        int skyR = isNight ? 18 : 122;
        int skyG = isNight ? 26 : 176;
        int skyB = isNight ? 54 : 244;

        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        for (int py = 0; py < h; py++) {
            double ny = (1.0 - 2.0 * (py + 0.5) / h) * halfTanH;
            for (int px = 0; px < w; px++) {
                double nx = (2.0 * (px + 0.5) / w - 1.0) * halfTanW;
                double dx = fx + nx * rx + ny * ux;
                double dy = fy + ny * uy;
                double dz = fz + nx * rz + ny * uz;
                double invLen = 1.0 / Math.sqrt(dx * dx + dy * dy + dz * dz);
                dx *= invLen; dy *= invLen; dz *= invLen;

                int rgb = traceRay(level, eye, dx, dy, dz, mpos, skyR, skyG, skyB);
                pixels[py * w + px] = rgb;
            }
        }

        // Overlay nearby entities + compact compass/POV HUD
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setFont(new Font("SansSerif", Font.BOLD, Math.max(9, h / 18)));
            for (Entity ent : nearby) {
                Vec3 endpoint = ent.getBoundingBox().getCenter();
                var obstruction = level.clip(new net.minecraft.world.level.ClipContext(eye,endpoint,
                    net.minecraft.world.level.ClipContext.Block.OUTLINE,
                    net.minecraft.world.level.ClipContext.Fluid.NONE,bot));
                if (obstruction.getType() != net.minecraft.world.phys.HitResult.Type.MISS) continue;
                Vec3 center = endpoint.subtract(eye);
                double depth = center.x * fx + center.y * fy + center.z * fz;
                if (depth < 0.8 || depth > 36.0) continue;
                double sxNorm = (center.x * rx + center.z * rz) / (depth * halfTanW);
                double syNorm = (center.x * ux + center.y * uy + center.z * uz) / (depth * halfTanH);
                if (Math.abs(sxNorm) > 1.05 || Math.abs(syNorm) > 1.05) continue;
                int cx = (int) Math.round((sxNorm * 0.5 + 0.5) * w);
                int cy = (int) Math.round((0.5 - syNorm * 0.5) * h);
                int bw = Math.max(6, (int) Math.round((ent.getBbWidth() / (depth * halfTanW)) * w * 0.5));
                int bh = Math.max(8, (int) Math.round((ent.getBbHeight() / (depth * halfTanH)) * h * 0.5));
                Color c = (ent instanceof Enemy) ? new Color(244, 63, 94)
                    : (ent instanceof ServerPlayer) ? new Color(56, 189, 248)
                    : (ent instanceof LivingEntity) ? new Color(74, 222, 128)
                    : new Color(250, 204, 21);
                g.setColor(c);
                g.drawRect(cx - bw / 2, cy - bh / 2, bw, bh);
                if (depth < 18.0) {
                    String tag = ent.getName().getString();
                    if (tag.length() > 14) tag = tag.substring(0, 14);
                    g.drawString(tag, Math.max(2, cx - bw / 2), Math.max(11, cy - bh / 2 - 2));
                }
            }
            // Crosshair
            g.setColor(new Color(255, 255, 255, 180));
            g.drawLine(w / 2 - 4, h / 2, w / 2 + 4, h / 2);
            g.drawLine(w / 2, h / 2 - 4, w / 2, h / 2 + 4);
            // Tiny status strip
            g.setColor(new Color(11, 17, 32, 175));
            g.fillRect(0, 0, w, 16);
            g.setColor(new Color(45, 212, 191));
            g.drawString(
                String.format("BOT POV (Voxel) %s @ %d,%d,%d", bot.getGameProfile().getName(), bot.getBlockX(), bot.getBlockY(), bot.getBlockZ()),
                6, 12
            );
        } finally {
            g.dispose();
        }

        return new SceneFrame(epoch,capturedAt,Math.max(160,Math.min(1280,maxEdge)),qPct,img);
    }

    public static BotFrameCapture.CapturedFrame encode(SceneFrame view) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var ios = new MemoryCacheImageOutputStream(baos)) {
            writer.setOutput(ios);
            var param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(view.qualityPct() / 100.0f);
            writer.write(null, new IIOImage(view.image(), null, null), param);
        } finally {
            writer.dispose();
        }

        return new BotFrameCapture.CapturedFrame(
            view.epoch(),
            BotFrameCapture.nextCaptureId(),
            view.capturedAtNs(),
            view.image().getWidth(),
            view.image().getHeight(),
            view.maxEdge(),
            view.qualityPct(),
            "bot_voxel",
            baos.toByteArray()
        );
    }

    private static int traceRay(
        ServerLevel level,
        Vec3 eye,
        double dx,
        double dy,
        double dz,
        BlockPos.MutableBlockPos mpos,
        int skyR,
        int skyG,
        int skyB
    ) {
        int bx = (int) Math.floor(eye.x);
        int by = (int) Math.floor(eye.y);
        int bz = (int) Math.floor(eye.z);

        int stepX = dx >= 0 ? 1 : -1;
        int stepY = dy >= 0 ? 1 : -1;
        int stepZ = dz >= 0 ? 1 : -1;

        double tDeltaX = Math.abs(dx) < 1e-8 ? 1e9 : Math.abs(1.0 / dx);
        double tDeltaY = Math.abs(dy) < 1e-8 ? 1e9 : Math.abs(1.0 / dy);
        double tDeltaZ = Math.abs(dz) < 1e-8 ? 1e9 : Math.abs(1.0 / dz);

        double tMaxX = dx >= 0 ? (bx + 1.0 - eye.x) * tDeltaX : (eye.x - bx) * tDeltaX;
        double tMaxY = dy >= 0 ? (by + 1.0 - eye.y) * tDeltaY : (eye.y - by) * tDeltaY;
        double tMaxZ = dz >= 0 ? (bz + 1.0 - eye.z) * tDeltaZ : (eye.z - bz) * tDeltaZ;

        double dist = 0.0;
        int hitAxis = 1;
        boolean sawWater = false;

        for (int i = 0; i < MAX_STEPS; i++) {
            if (tMaxX < tMaxY) {
                if (tMaxX < tMaxZ) {
                    bx += stepX; dist = tMaxX; tMaxX += tDeltaX; hitAxis = 0;
                } else {
                    bz += stepZ; dist = tMaxZ; tMaxZ += tDeltaZ; hitAxis = 2;
                }
            } else {
                if (tMaxY < tMaxZ) {
                    by += stepY; dist = tMaxY; tMaxY += tDeltaY; hitAxis = 1;
                } else {
                    bz += stepZ; dist = tMaxZ; tMaxZ += tDeltaZ; hitAxis = 2;
                }
            }
            if (by < level.getMinBuildHeight() || by >= level.getMaxBuildHeight()) break;
            mpos.set(bx, by, bz);
            if (!level.hasChunkAt(mpos)) break;
            BlockState bs = level.getBlockState(mpos);
            if (bs.isAir()) continue;

            if (!bs.getFluidState().isEmpty() && !bs.blocksMotion()) {
                if (!sawWater) {
                    sawWater = true;
                    // Semi-transparent water tint if deep
                    if (i > 2) {
                        double fog = Math.min(0.75, dist / (MAX_STEPS * 1.1));
                        int r = (int) (36 * (1 - fog) + skyR * fog);
                        int g = (int) (118 * (1 - fog) + skyG * fog);
                        int b = (int) (215 * (1 - fog) + skyB * fog);
                        return (r << 16) | (g << 8) | b;
                    }
                }
                continue;
            }

            // Use actual generic outline geometry: slabs, fences and plants are not full cubes.
            if (bs.getShape(level,mpos).clip(eye,eye.add(dx*64,dy*64,dz*64),mpos) == null) continue;
            MapColor mc = bs.getMapColor(level, mpos);
            int col = mc != null ? mc.col : 0x7A7A7A;
            if (col == 0) col = 0x6E8B57;
            int cr = (col >> 16) & 0xFF;
            int cg = (col >> 8) & 0xFF;
            int cb = col & 0xFF;

            // Directional face shading (top bright, sides medium, bottom dark)
            double shade = (hitAxis == 1) ? (stepY < 0 ? 1.06 : 0.65) : (hitAxis == 0 ? 0.84 : 0.74);
            double fog = Math.min(0.68, dist / (MAX_STEPS * 1.15));
            int r = clamp255((int) (cr * shade * (1.0 - fog) + skyR * fog));
            int g = clamp255((int) (cg * shade * (1.0 - fog) + skyG * fog));
            int b = clamp255((int) (cb * shade * (1.0 - fog) + skyB * fog));
            if (sawWater) {
                r = (r * 3 + 30) / 4;
                g = (g * 3 + 115) / 4;
                b = (b * 3 + 220) / 4;
            }
            return (r << 16) | (g << 8) | b;
        }

        // Sky gradient
        double up = Math.max(0.0, Math.min(1.0, dy * 0.5 + 0.5));
        int r = clamp255((int) (skyR * (0.75 + 0.25 * up)));
        int g = clamp255((int) (skyG * (0.78 + 0.22 * up)));
        int b = clamp255((int) (skyB * (0.85 + 0.15 * up)));
        return (r << 16) | (g << 8) | b;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (Math.min(255, v));
    }
}
