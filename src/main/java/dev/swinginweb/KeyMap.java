package dev.swinginweb;

import java.awt.event.KeyEvent;
import java.util.HashMap;
import java.util.Map;

/**
 * Maps browser keyboard codes (KeyboardEvent.code) to AWT VK_* key codes.
 * Using physical codes keeps the mapping layout independent; the character
 * produced by the key (KeyboardEvent.key) is carried separately as keyChar.
 */
final class KeyMap {

    private static final Map<String, Integer> CODES = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) {
            CODES.put("Key" + c, (int) c);
        }
        for (char c = '0'; c <= '9'; c++) {
            CODES.put("Digit" + c, (int) c);
        }
        CODES.put("Numpad0", KeyEvent.VK_NUMPAD0);
        CODES.put("Numpad1", KeyEvent.VK_NUMPAD1);
        CODES.put("Numpad2", KeyEvent.VK_NUMPAD2);
        CODES.put("Numpad3", KeyEvent.VK_NUMPAD3);
        CODES.put("Numpad4", KeyEvent.VK_NUMPAD4);
        CODES.put("Numpad5", KeyEvent.VK_NUMPAD5);
        CODES.put("Numpad6", KeyEvent.VK_NUMPAD6);
        CODES.put("Numpad7", KeyEvent.VK_NUMPAD7);
        CODES.put("Numpad8", KeyEvent.VK_NUMPAD8);
        CODES.put("Numpad9", KeyEvent.VK_NUMPAD9);

        for (int i = 1; i <= 12; i++) {
            CODES.put("F" + i, KeyEvent.VK_F1 + i - 1);
        }

        CODES.put("ArrowUp", KeyEvent.VK_UP);
        CODES.put("ArrowDown", KeyEvent.VK_DOWN);
        CODES.put("ArrowLeft", KeyEvent.VK_LEFT);
        CODES.put("ArrowRight", KeyEvent.VK_RIGHT);
        CODES.put("Home", KeyEvent.VK_HOME);
        CODES.put("End", KeyEvent.VK_END);
        CODES.put("PageUp", KeyEvent.VK_PAGE_UP);
        CODES.put("PageDown", KeyEvent.VK_PAGE_DOWN);
        CODES.put("Insert", KeyEvent.VK_INSERT);
        CODES.put("Delete", KeyEvent.VK_DELETE);
        CODES.put("Backspace", KeyEvent.VK_BACK_SPACE);
        CODES.put("Enter", KeyEvent.VK_ENTER);
        CODES.put("NumpadEnter", KeyEvent.VK_ENTER);
        CODES.put("Space", KeyEvent.VK_SPACE);
        CODES.put("Tab", KeyEvent.VK_TAB);
        CODES.put("Escape", KeyEvent.VK_ESCAPE);

        CODES.put("Minus", KeyEvent.VK_MINUS);
        CODES.put("Equal", KeyEvent.VK_EQUALS);
        CODES.put("BracketLeft", KeyEvent.VK_OPEN_BRACKET);
        CODES.put("BracketRight", KeyEvent.VK_CLOSE_BRACKET);
        CODES.put("Backslash", KeyEvent.VK_BACK_SLASH);
        CODES.put("Semicolon", KeyEvent.VK_SEMICOLON);
        CODES.put("Quote", KeyEvent.VK_QUOTE);
        CODES.put("Comma", KeyEvent.VK_COMMA);
        CODES.put("Period", KeyEvent.VK_PERIOD);
        CODES.put("Slash", KeyEvent.VK_SLASH);
        CODES.put("Backquote", KeyEvent.VK_BACK_QUOTE);
        CODES.put("IntlBackslash", KeyEvent.VK_BACK_SLASH);

        CODES.put("ShiftLeft", KeyEvent.VK_SHIFT);
        CODES.put("ShiftRight", KeyEvent.VK_SHIFT);
        CODES.put("ControlLeft", KeyEvent.VK_CONTROL);
        CODES.put("ControlRight", KeyEvent.VK_CONTROL);
        CODES.put("AltLeft", KeyEvent.VK_ALT);
        CODES.put("AltRight", KeyEvent.VK_ALT);
        CODES.put("MetaLeft", KeyEvent.VK_META);
        CODES.put("MetaRight", KeyEvent.VK_META);

        CODES.put("CapsLock", KeyEvent.VK_CAPS_LOCK);
        CODES.put("NumLock", KeyEvent.VK_NUM_LOCK);
        CODES.put("ScrollLock", KeyEvent.VK_SCROLL_LOCK);
        CODES.put("PrintScreen", KeyEvent.VK_PRINTSCREEN);
        CODES.put("Pause", KeyEvent.VK_PAUSE);
        CODES.put("ContextMenu", KeyEvent.VK_CONTEXT_MENU);

        CODES.put("NumpadAdd", KeyEvent.VK_ADD);
        CODES.put("NumpadSubtract", KeyEvent.VK_SUBTRACT);
        CODES.put("NumpadMultiply", KeyEvent.VK_MULTIPLY);
        CODES.put("NumpadDivide", KeyEvent.VK_DIVIDE);
        CODES.put("NumpadDecimal", KeyEvent.VK_DECIMAL);
        CODES.put("NumpadComma", KeyEvent.VK_COMMA);
    }

    private KeyMap() {
    }

    /**
     * @param code KeyboardEvent.code (e.g. "KeyA", "Enter"); may be null/unknown
     * @param key  KeyboardEvent.key (e.g. "a", "Enter"); used as fallback for letters/digits
     * @return AWT VK_* code, or 0 if the key cannot be mapped
     */
    static int toVkCode(String code, String key) {
        if (code != null) {
            Integer vk = CODES.get(code);
            if (vk != null) {
                return vk;
            }
        }
        if (key != null && key.length() == 1) {
            char c = Character.toUpperCase(key.charAt(0));
            if (c >= 'A' && c <= 'Z') {
                return c;
            }
            if (c >= '0' && c <= '9') {
                return c;
            }
            // Generic fallback: let the toolkit name the VK for this character
            // (covers punctuation, space, symbols, non-US layouts, ...).
            int vk = KeyEvent.getExtendedKeyCodeForChar(key.charAt(0));
            if (vk != KeyEvent.VK_UNDEFINED) {
                return vk;
            }
        }
        return 0;
    }
}