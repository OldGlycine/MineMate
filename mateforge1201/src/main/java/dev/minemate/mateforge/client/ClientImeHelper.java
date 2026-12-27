package dev.minemate.mateforge.client;

import com.mojang.logging.LogUtils;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import dev.minemate.mateforge.control.ControlFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractCommandBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import org.slf4j.Logger;

import java.util.Locale;

/**
 * Built-in GTNH-style automatic IME switcher (macOS Carbon HIToolbox + Windows Imm32 via bundled JNA).
 *
 * <ul>
 *   <li>During gameplay (no text-input screen/widget focused): saves any active CJK/non-ASCII input source and
 *       switches to ASCII/English so WASD/E/Space never pop up IME candidate bars.</li>
 *   <li>When Chat, Signs, Books, Anvils, EditBoxes, or modded search fields (JEI/EMI/REI/FTB/AE2) are focused:
 *       automatically restores the saved CJK/non-ASCII input source.</li>
 *   <li>When the Minecraft window loses focus: restores the user's saved input source so switching back to other
 *       desktop apps feels seamless.</li>
 * </ul>
 *
 * Opt-out via {@code -Dmateforge.autoIme=false}. Fails closed (graceful no-op) on unsupported OSes.
 */
public final class ClientImeHelper {
    private static final Logger LOG = LogUtils.getLogger();
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("mateforge.autoIme", "true"));
    private static final Backend BACKEND = createBackend();

    private static Boolean lastImeAllowed;
    private static boolean lastWindowActive;
    private static boolean autoSwitchedToAscii;

    private ClientImeHelper() {}

    interface Backend {
        /** Switch OS input method to ASCII/English, remembering previous non-ASCII IME if active. Returns true if switched. */
        boolean switchToAscii();
        /** Restore previously saved non-ASCII IME (no-op if none saved). */
        void restoreNonAscii();
        String name();
    }

    /** Pure helper for unit testing text-widget class name heuristics across modded GUIs (JEI/EMI/REI/FTB/AE2). */
    static boolean isTextWidgetClassName(String simpleName) {
        if (simpleName == null || simpleName.isBlank()) return false;
        String low = simpleName.toLowerCase(Locale.ROOT);
        return low.contains("editbox")
            || low.contains("textbox")
            || low.contains("textfield")
            || low.contains("searchfield")
            || low.contains("textinput")
            || low.contains("multilineedit");
    }

    /** Determine whether the current Minecraft screen expects typed text input. */
    static boolean isTextInputActive(Screen screen) {
        if (screen == null) return false;
        if (screen instanceof ChatScreen
            || screen instanceof AbstractSignEditScreen
            || screen instanceof BookEditScreen
            || screen instanceof AbstractCommandBlockEditScreen
            || screen instanceof AnvilScreen) {
            return true;
        }
        if (screen instanceof CreativeModeInventoryScreen creative && creative.isInventoryOpen()) {
            // Creative search tab exposes an EditBox; check focused widget below.
        }
        GuiEventListener focused = screen.getFocused();
        int depth = 0;
        while (focused != null && depth++ < 8) {
            if (focused instanceof EditBox eb) {
                if (eb.canConsumeInput()) return true;
            }
            if (isTextWidgetClassName(focused.getClass().getSimpleName())) {
                return true;
            }
            if (focused instanceof ContainerEventHandler container) {
                GuiEventListener next = container.getFocused();
                if (next == focused) break;
                focused = next;
            } else {
                break;
            }
        }
        return isTextWidgetClassName(screen.getClass().getSimpleName());
    }

    /** Called every client tick on the main/render thread. */
    public static void tick(Minecraft mc) {
        if (!ENABLED || BACKEND == null || mc == null) return;
        boolean winActive = mc.isWindowActive();
        if (!winActive) {
            if (lastWindowActive && autoSwitchedToAscii) {
                try { BACKEND.restoreNonAscii(); } catch (Throwable ignored) {}
                autoSwitchedToAscii = false;
            }
            lastWindowActive = false;
            lastImeAllowed = null;
            return;
        }
        lastWindowActive = true;
        boolean imeAllowed = isTextInputActive(mc.screen);
        if (lastImeAllowed != null && lastImeAllowed == imeAllowed) {
            return;
        }
        lastImeAllowed = imeAllowed;
        try {
            if (imeAllowed) {
                BACKEND.restoreNonAscii();
                autoSwitchedToAscii = false;
            } else {
                if (BACKEND.switchToAscii()) {
                    autoSwitchedToAscii = true;
                }
            }
        } catch (Throwable ex) {
            LOG.debug("MateForge AutoIME {} switch error: {}", BACKEND.name(), ex.toString());
        }
    }

    private static Backend createBackend() {
        if (!ENABLED) {
            ControlFrame.setImeStatus("disabled_by_property");
            return null;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("mac")) {
                var b = new MacOsCarbonBackend();
                ControlFrame.setImeStatus("enabled:macOS-Carbon");
                LOG.info("MateForge AutoIME enabled (macOS Carbon HIToolbox)");
                return b;
            }
            if (os.contains("win")) {
                var b = new WindowsImmBackend();
                ControlFrame.setImeStatus("enabled:Windows-Imm32");
                LOG.info("MateForge AutoIME enabled (Windows Imm32)");
                return b;
            }
            ControlFrame.setImeStatus("unsupported_os:" + os);
        } catch (Throwable ex) {
            ControlFrame.setImeStatus("init_failed:" + ex.getClass().getSimpleName() + ":" + ex.getMessage());
            LOG.warn("MateForge AutoIME disabled (native init failed): {}", ex.toString());
        }
        return null;
    }

    // ---- macOS Carbon HIToolbox backend ----
    public interface CarbonLib extends Library {
        Pointer TISCopyCurrentKeyboardInputSource();
        Pointer TISCopyCurrentASCIICapableKeyboardInputSource();
        Pointer TISGetInputSourceProperty(Pointer inputSource, Pointer propertyKey);
        int TISSelectInputSource(Pointer inputSource);
    }

    public interface CoreFoundationLib extends Library {
        Pointer CFRetain(Pointer cf);
        void CFRelease(Pointer cf);
        boolean CFBooleanGetValue(Pointer cfBool);
    }

    private static final class MacOsCarbonBackend implements Backend {
        private final CarbonLib carbon;
        private final CoreFoundationLib cf;
        private final Pointer kAsciiCapable;
        private Pointer savedNonAscii;

        MacOsCarbonBackend() {
            this.carbon = Native.load("Carbon", CarbonLib.class);
            this.cf = Native.load("CoreFoundation", CoreFoundationLib.class);
            NativeLibrary carbonNative = NativeLibrary.getInstance("Carbon");
            Pointer sym = carbonNative.getGlobalVariableAddress("kTISPropertyInputSourceIsASCIICapable");
            this.kAsciiCapable = sym.getPointer(0);
            // Smoke-test read on init (does not mutate active input source)
            Pointer cur = carbon.TISCopyCurrentKeyboardInputSource();
            if (cur == null) throw new IllegalStateException("TISCopyCurrentKeyboardInputSource returned null");
            cf.CFRelease(cur);
        }

        private boolean isAscii(Pointer src) {
            if (src == null || kAsciiCapable == null) return true;
            Pointer flag = carbon.TISGetInputSourceProperty(src, kAsciiCapable);
            return flag != null && cf.CFBooleanGetValue(flag);
        }

        @Override
        public boolean switchToAscii() {
            Pointer cur = carbon.TISCopyCurrentKeyboardInputSource();
            if (cur == null) return false;
            try {
                if (isAscii(cur)) {
                    return false;
                }
                if (savedNonAscii != null) {
                    cf.CFRelease(savedNonAscii);
                }
                savedNonAscii = cf.CFRetain(cur);
                Pointer ascii = carbon.TISCopyCurrentASCIICapableKeyboardInputSource();
                if (ascii == null) return false;
                try {
                    return carbon.TISSelectInputSource(ascii) == 0;
                } finally {
                    cf.CFRelease(ascii);
                }
            } finally {
                cf.CFRelease(cur);
            }
        }

        @Override
        public void restoreNonAscii() {
            if (savedNonAscii == null) return;
            Pointer cur = carbon.TISCopyCurrentKeyboardInputSource();
            try {
                if (cur != null && !isAscii(cur)) {
                    // User already switched to a non-ASCII IME manually; keep it up to date.
                    cf.CFRelease(savedNonAscii);
                    savedNonAscii = cf.CFRetain(cur);
                    return;
                }
                carbon.TISSelectInputSource(savedNonAscii);
            } finally {
                if (cur != null) cf.CFRelease(cur);
            }
        }

        @Override
        public String name() { return "macOS-Carbon"; }
    }

    // ---- Windows Imm32 backend ----
    public interface User32Lib extends Library {
        Pointer GetForegroundWindow();
    }

    public interface Imm32Lib extends Library {
        Pointer ImmGetContext(Pointer hwnd);
        boolean ImmGetOpenStatus(Pointer himc);
        boolean ImmSetOpenStatus(Pointer himc, boolean open);
        boolean ImmReleaseContext(Pointer hwnd, Pointer himc);
    }

    private static final class WindowsImmBackend implements Backend {
        private final User32Lib user32 = Native.load("user32", User32Lib.class);
        private final Imm32Lib imm32 = Native.load("imm32", Imm32Lib.class);
        private boolean savedWasOpen;

        @Override
        public boolean switchToAscii() {
            Pointer hwnd = user32.GetForegroundWindow();
            if (hwnd == null) return false;
            Pointer himc = imm32.ImmGetContext(hwnd);
            if (himc == null) return false;
            try {
                if (!imm32.ImmGetOpenStatus(himc)) return false;
                savedWasOpen = true;
                return imm32.ImmSetOpenStatus(himc, false);
            } finally {
                imm32.ImmReleaseContext(hwnd, himc);
            }
        }

        @Override
        public void restoreNonAscii() {
            if (!savedWasOpen) return;
            Pointer hwnd = user32.GetForegroundWindow();
            if (hwnd == null) return;
            Pointer himc = imm32.ImmGetContext(hwnd);
            if (himc == null) return;
            try {
                imm32.ImmSetOpenStatus(himc, true);
            } finally {
                imm32.ImmReleaseContext(hwnd, himc);
            }
        }

        @Override
        public String name() { return "Windows-Imm32"; }
    }
}
