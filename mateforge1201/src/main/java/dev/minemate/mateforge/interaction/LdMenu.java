package dev.minemate.mateforge.interaction;

import java.lang.reflect.*;
import java.util.Map;
import net.minecraft.world.inventory.*;

/** Resolve only for a live LDLib menu. Never treat an unrecognized LDLib slot as safe. */
final class LdMenu {
    private static final String GUI="com.lowdragmc.lowdraglib.gui.";
    private final Object ui,holder;
    private final Method slots,invalid;
    private final Class<?> phantom;
    private final Field playerContainer;

    static LdMenu adapt(AbstractContainerMenu menu) {
        for (Class<?> c=menu.getClass();c!=null;c=c.getSuperclass()) {
            if (c.getName().equals(GUI+"modular.ModularUIContainer")) {
                try { return new LdMenu(c,menu); }
                catch (ReflectiveOperationException | LinkageError ex) {
                    throw new IllegalStateException("ldlib_menu_unsupported",ex);
                }
            }
        }
        return null;
    }
    private LdMenu(Class<?> type,Object menu) throws ReflectiveOperationException {
        ui=type.getMethod("getModularUI").invoke(menu);
        slots=ui.getClass().getMethod("getSlotMap");
        var field=ui.getClass().getField("holder");
        holder=field.get(ui);
        invalid=field.getType().getMethod("isInvalid");
        playerContainer=Class.forName(GUI+"widget.SlotWidget",false,type.getClassLoader()).getField("isPlayerContainer");
        phantom=Class.forName(GUI+"widget.PhantomSlotWidget",false,type.getClassLoader());
    }
    void validate() {
        try {
            if (holder==null || Boolean.TRUE.equals(invalid.invoke(holder))) throw new IllegalStateException("menu_invalid");
        } catch (ReflectiveOperationException | LinkageError ex) {
            throw new IllegalStateException("ldlib_validation_failed",ex);
        }
    }
    boolean player(Slot slot) {
        try {
            var widget=((Map<?,?>)slots.invoke(ui)).get(slot);
            return widget!=null && playerContainer.getBoolean(widget);
        } catch (ReflectiveOperationException | LinkageError ex) {
            throw new IllegalStateException("ldlib_slot_unknown",ex);
        }
    }
    boolean ghost(Slot slot) {
        try {
            var widget=((Map<?,?>)slots.invoke(ui)).get(slot);
            return widget==null || phantom.isInstance(widget);
        } catch (ReflectiveOperationException | LinkageError ex) {
            throw new IllegalStateException("ldlib_slot_unknown",ex);
        }
    }
}
