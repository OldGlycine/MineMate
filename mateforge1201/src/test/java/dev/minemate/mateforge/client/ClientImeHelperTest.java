package dev.minemate.mateforge.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientImeHelperTest {
    @Test void detectsVanillaAndModdedTextWidgetNames() {
        assertTrue(ClientImeHelper.isTextWidgetClassName("EditBox"));
        assertTrue(ClientImeHelper.isTextWidgetClassName("GuiTextFieldFilter"));
        assertTrue(ClientImeHelper.isTextWidgetClassName("EmiSearchWidgetTextBox"));
        assertTrue(ClientImeHelper.isTextWidgetClassName("SearchFieldWidget"));
        assertTrue(ClientImeHelper.isTextWidgetClassName("MultilineEditBox"));
        assertFalse(ClientImeHelper.isTextWidgetClassName("Button"));
        assertFalse(ClientImeHelper.isTextWidgetClassName("InventoryScreen"));
        assertFalse(ClientImeHelper.isTextWidgetClassName(""));
        assertFalse(ClientImeHelper.isTextWidgetClassName(null));
    }
}
