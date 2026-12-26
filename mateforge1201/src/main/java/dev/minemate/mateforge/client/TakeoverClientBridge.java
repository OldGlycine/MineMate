package dev.minemate.mateforge.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.minemate.mateforge.control.BotFrameCapture;
import dev.minemate.mateforge.control.ControlFrame;
import dev.minemate.mateforge.control.FrameCapture;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

@Mod.EventBusSubscriber(modid="mateforge",value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class TakeoverClientBridge {
    private static final ExecutorService FRAME_ENCODER = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(1),
        r -> {
            Thread t = new Thread(r, "mateforge-frame-encoder");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        },
        new ThreadPoolExecutor.AbortPolicy()
    );
    private static LocalPlayer last;
    private static Object level;
    private static ControlFrame swung;
    private static TextureTarget blitTarget;
    private static int blitW, blitH;
    private static boolean gpuBlitDisabled;

    private static KeyMapping[] keys(Minecraft mc) {
        var o=mc.options;
        return new KeyMapping[]{o.keyUp,o.keyDown,o.keyLeft,o.keyRight,o.keyJump,o.keyShift};
    }
    public static boolean shouldRevokeKey(boolean hasScreen, boolean frameLive, boolean isEscape, boolean isMovementKey) {
        return shouldRevokeKey(hasScreen, frameLive, false, isEscape, isMovementKey);
    }
    public static boolean shouldRevokeKey(boolean hasScreen, boolean frameLive, boolean taskActive, boolean isEscape, boolean isMovementKey) {
        if (hasScreen) return false;
        if (isMovementKey) return true;
        return isEscape && (frameLive || taskActive);
    }
    private static void key(int code,int scan) {
        var mc=Minecraft.getInstance();
        var f=ControlFrame.current();
        if (f==null) return;
        boolean hasScreen=mc.screen!=null;
        boolean isEscape=code==GLFW.GLFW_KEY_ESCAPE;
        boolean isMove=false;
        for (var key:keys(mc)) if (key.matches(code,scan)) { isMove=true; break; }
        if (shouldRevokeKey(hasScreen,f.live(),ControlFrame.taskActive(),isEscape,isMove)) f.revoke("manual_input");
    }
    @SubscribeEvent public static void key(InputEvent.Key e) {
        if (e.getAction()!=GLFW.GLFW_RELEASE) key(e.getKey(),e.getScanCode());
    }
    private static void destroyBlitTarget() {
        if (blitTarget != null) {
            try { blitTarget.destroyBuffers(); } catch (Throwable ignored) {}
            blitTarget = null;
            blitW = 0;
            blitH = 0;
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        var f=ControlFrame.current();
        if (f!=null) f.revoke("disconnected");
        ControlFrame.heartbeat(null);
        ControlFrame.setTaskActive(false);
        FrameCapture.onWorldReset();
        BotFrameCapture.onWorldReset();
        destroyBlitTarget();
        last=null;
        level=null;
    }
    public static boolean isFocusPaused(boolean windowActive, boolean pauseOnLostFocus) {
        return !windowActive && pauseOnLostFocus;
    }
    private static void publishHeartbeat(Minecraft mc) {
        var p = mc.player;
        if (p != null && p.isAlive() && mc.level != null && mc.getConnection() != null && mc.hasSingleplayerServer()) {
            if (ControlFrame.consumeCloseScreenRequest() && mc.screen != null && !mc.isPaused()) {
                mc.setScreen(null);
            }
            boolean paused = mc.isPaused() || isFocusPaused(mc.isWindowActive(), mc.options.pauseOnLostFocus);
            ControlFrame.heartbeat(p.getUUID(), true, paused, mc.screen != null, mc.isWindowActive());
            FrameCapture.clientAlive();
        } else {
            ControlFrame.heartbeat(null);
        }
    }
    private static ControlFrame checkLease(Minecraft mc) {
        var p=mc.player;
        var f=ControlFrame.current();
        if (f==null) return null;
        if (p==null || mc.getConnection()==null || !mc.hasSingleplayerServer()) {
            f.revoke("disconnected");
            return null;
        }
        if (!p.isAlive()) {
            f.revoke("player_died");
            return null;
        }
        if (level!=mc.level) {
            f.revoke("dimension_changed");
            return null;
        }
        if (p!=last) {
            f.revoke("player_replaced");
            return null;
        }
        if (!p.getUUID().equals(f.targetUuid())) return null;
        // Never inject locomotion/look while paused, focus-paused (when pauseOnLostFocus=true), or any GUI screen is open.
        if (mc.isPaused() || mc.screen != null || isFocusPaused(mc.isWindowActive(), mc.options.pauseOnLostFocus)) {
            return null;
        }
        for (var k:keys(mc)) if (k.isDown()) {
            f.revoke("manual_input");
            return null;
        }
        return f;
    }
    private static ControlFrame check(Minecraft mc) {
        var f = checkLease(mc);
        return (f != null && f.live()) ? f : null;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        if (level != null && mc.level != level) {
            // Dimension transition / world switch: invalidate cached frames & pending observations immediately!
            FrameCapture.onWorldReset();
            BotFrameCapture.onWorldReset();
            destroyBlitTarget();
        }
        check(mc);
        last=mc.player;
        level=mc.level;
        publishHeartbeat(mc);
    }
    private static NativeImage captureTargetImage(Minecraft mc, int maxEdge) {
        RenderTarget main = mc.getMainRenderTarget();
        int srcW = main.width;
        int srcH = main.height;
        int srcMax = Math.max(srcW, srcH);
        if (!gpuBlitDisabled && srcMax > maxEdge && srcW > 0 && srcH > 0) {
            double scale = maxEdge / (double) srcMax;
            int dw = Math.max(2, (int) Math.round(srcW * scale));
            int dh = Math.max(2, (int) Math.round(srcH * scale));
            int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int[] prevViewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);
            try {
                if (blitTarget == null || blitW != dw || blitH != dh) {
                    destroyBlitTarget();
                    blitTarget = new TextureTarget(dw, dh, false, Minecraft.ON_OSX);
                    blitW = dw;
                    blitH = dh;
                }
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blitTarget.frameBufferId);
                GL30.glBlitFramebuffer(0, 0, srcW, srcH, 0, 0, dw, dh, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
                int glErr = GL11.glGetError();
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
                if (glErr == GL11.GL_NO_ERROR) {
                    NativeImage downscaled = Screenshot.takeScreenshot(blitTarget);
                    FrameCapture.setGpuBlitActive(true);
                    return downscaled;
                }
                gpuBlitDisabled = true;
                FrameCapture.setGpuBlitActive(false);
                destroyBlitTarget();
            } catch (Throwable ignored) {
                gpuBlitDisabled = true;
                FrameCapture.setGpuBlitActive(false);
                destroyBlitTarget();
            } finally {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
                GL11.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
            }
        }
        FrameCapture.setGpuBlitActive(false);
        return Screenshot.takeScreenshot(main);
    }
    private static Entity findClientBotEntity(Minecraft mc, java.util.UUID botUuid, String botName) {
        if (mc.level == null) return null;
        if (botUuid != null) {
            var p = mc.level.getPlayerByUUID(botUuid);
            if (p != null) return p;
        }
        if (botName != null && !botName.isBlank()) {
            for (var p : mc.level.players()) {
                if (botName.equalsIgnoreCase(p.getGameProfile().getName())) return p;
            }
        }
        return null;
    }

    private static void handleBotPovStart(Minecraft mc, float partialTick) {
        if (BotFrameCapture.isEncoding() || BotFrameCapture.isGlDisabled()) return;
        var req = BotFrameCapture.poll();
        if (req == null) return;
        if (mc.level == null || mc.player == null || mc.isPaused()) {
            BotFrameCapture.fail(req, new IllegalStateException("bot_gl_unavailable"));
            return;
        }
        Entity botEnt = findClientBotEntity(mc, req.botUuid(), req.botName());
        if (botEnt == null || botEnt == mc.player || !botEnt.isAlive() || botEnt.distanceToSqr(mc.player) > 128.0 * 128.0) {
            BotFrameCapture.fail(req, new IllegalStateException("bot_out_of_client_range"));
            return;
        }
        // Forge 1.20.1 renderLevel mutates the shared renderer, frustum and main target.
        // Restoring camera/options cannot make that nested render isolated (especially with
        // shader mods). Until an independent renderer exists, fail BEFORE touching GL.
        BotFrameCapture.disableGl();
        BotFrameCapture.fail(req, new IllegalStateException("bot_gl_isolation_unavailable"));
    }

    @SubscribeEvent public static void renderTick(TickEvent.RenderTickEvent e) {
        var mc = Minecraft.getInstance();
        if (e.phase == TickEvent.Phase.START) {
            handleBotPovStart(mc, e.renderTickTime);
            return;
        }
        if (e.phase != TickEvent.Phase.END) return;
        publishHeartbeat(mc);
        // Backpressure BEFORE touching GPU or polling: never allocate raw pixel arrays while encoder is busy!
        if (FrameCapture.isEncoding()) return;
        var req = FrameCapture.poll();
        if (req == null) return;
        if (!FrameCapture.tryBeginEncode()) {
            FrameCapture.fail(req, new IllegalStateException("frame_busy"));
            return;
        }
        long t0 = System.nanoTime();
        int sw, sh;
        int[] abgr;
        long capturedAtNs;
        try (NativeImage img = captureTargetImage(mc, req.maxEdge())) {
            capturedAtNs = System.nanoTime();
            sw = img.getWidth();
            sh = img.getHeight();
            abgr = new int[sw * sh];
            int idx = 0;
            for (int y = 0; y < sh; y++) {
                for (int x = 0; x < sw; x++) {
                    abgr[idx++] = img.getPixelRGBA(x, y);
                }
            }
        } catch (Throwable ex) {
            FrameCapture.endEncode();
            FrameCapture.fail(req, ex);
            return;
        } finally {
            FrameCapture.recordRenderCaptureNs(System.nanoTime() - t0);
        }
        final int fSw = sw, fSh = sh;
        final long fCapturedAt = capturedAtNs;
        try {
            FRAME_ENCODER.execute(() -> {
                try {
                    int dw = fSw, dh = fSh;
                    int max = Math.max(fSw, fSh);
                    if (max > req.maxEdge()) {
                        double scale = req.maxEdge() / (double) max;
                        dw = Math.max(2, (int) Math.round(fSw * scale));
                        dh = Math.max(2, (int) Math.round(fSh * scale));
                    }
                    BufferedImage src = new BufferedImage(fSw, fSh, BufferedImage.TYPE_INT_RGB);
                    int[] dst = ((DataBufferInt) src.getRaster().getDataBuffer()).getData();
                    for (int i = 0; i < abgr.length; i++) {
                        int px = abgr[i];
                        dst[i] = ((px & 0xFF) << 16) | (px & 0xFF00) | ((px >>> 16) & 0xFF);
                    }
                    BufferedImage out = src;
                    if (dw != fSw || dh != fSh) {
                        out = new BufferedImage(dw, dh, BufferedImage.TYPE_INT_RGB);
                        Graphics2D g = out.createGraphics();
                        try {
                            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                            g.drawImage(src, 0, 0, dw, dh, null);
                        } finally {
                            g.dispose();
                        }
                    }
                    ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
                    var writers = ImageIO.getImageWritersByFormatName("jpeg");
                    var writer = writers.next();
                    try (var ios = new MemoryCacheImageOutputStream(baos)) {
                        writer.setOutput(ios);
                        var param = writer.getDefaultWriteParam();
                        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                        param.setCompressionQuality(req.quality());
                        writer.write(null, new IIOImage(out, null, null), param);
                    } finally {
                        writer.dispose();
                    }
                    var frame = new FrameCapture.CapturedFrame(
                        req.epoch(),
                        FrameCapture.nextCaptureId(),
                        fCapturedAt,
                        dw,
                        dh,
                        req.maxEdge(),
                        req.qualityPct(),
                        baos.toByteArray()
                    );
                    FrameCapture.complete(req, frame);
                } catch (Throwable ex) {
                    FrameCapture.fail(req, ex);
                } finally {
                    FrameCapture.endEncode();
                }
            });
        } catch (RejectedExecutionException rej) {
            FrameCapture.endEncode();
            FrameCapture.fail(req, new IllegalStateException("frame_busy", rej));
        }
    }
    public static boolean shouldAutoFloat(boolean underWater, boolean inWater, int airSupply, int maxAirSupply) {
        return underWater || (inWater && airSupply < maxAirSupply);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void input(MovementInputUpdateEvent e) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || e.getEntity()!=mc.player) return;
        var lease=checkLease(mc);
        if (lease==null) return;
        var input=e.getInput();
        if (input.forwardImpulse!=0 || input.leftImpulse!=0 || input.jumping || input.shiftKeyDown) {
            lease.revoke("manual_input");
            return;
        }
        boolean autoFloat = shouldAutoFloat(
            mc.player.isUnderWater(),
            mc.player.isInWater(),
            mc.player.getAirSupply(),
            mc.player.getMaxAirSupply()
        );
        if (!lease.live()) {
            // Universal survival reflex while 1P takeover is active and idle/thinking in water: keep afloat so AI never sinks & drowns!
            if (autoFloat) {
                input.jumping = true;
                ControlFrame.markInputApplied();
            }
            return;
        }
        input.forwardImpulse=lease.forward();
        input.leftImpulse=lease.left();
        input.up=lease.forward()>0;
        input.down=lease.forward()<0;
        input.left=lease.left()>0;
        input.right=lease.left()<0;
        input.jumping=lease.jump() || autoFloat;
        input.shiftKeyDown=lease.sneak();
        mc.player.setYRot(lease.yaw());
        mc.player.setXRot(lease.pitch());
        if (lease.swing() && swung!=lease) {
            swung=lease;
            mc.player.swing(InteractionHand.MAIN_HAND);
        }
        ControlFrame.markInputApplied();
    }
}
