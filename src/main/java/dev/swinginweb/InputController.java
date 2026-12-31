package dev.swinginweb;

import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.SwingUtilities;

/**
 * Injects mouse and keyboard events from the browser into the running Swing
 * application. Events are dispatched as real AWT events on the EDT, so every
 * Swing feature (focus, key bindings, menu accelerators, tooltips, painting)
 * behaves exactly as it would with local hardware input.
 */
final class InputController {

    static final boolean DEBUG = Boolean.getBoolean("swinginweb.debug");
    static final long T0 = System.currentTimeMillis();

    /**
     * Debug tap: log every mouse event the toolkit dispatches (including the
     * synthetic ones Swing generates internally), to trace event flow.
     */
    static void installDebugTap() {
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (e instanceof java.awt.event.MouseEvent me) {
                System.out.println("[tap t+" + (System.currentTimeMillis() - T0) + "] " + idName(me.getID())
                        + " src=" + (me.getComponent() == null ? "?" : me.getComponent().getClass().getSimpleName())
                        + " consumed=" + me.isConsumed()
                        + " button=" + me.getButton()
                        + " mods=" + Integer.toHexString(me.getModifiersEx()));
            } else if (e instanceof java.awt.event.WindowEvent we) {
                System.out.println("[tap t+" + (System.currentTimeMillis() - T0) + "] WIN " + we.getID()
                        + " src=" + (we.getWindow() == null ? "?" : we.getWindow().getClass().getSimpleName()));
            }
        }, java.awt.AWTEvent.MOUSE_EVENT_MASK | java.awt.AWTEvent.MOUSE_MOTION_EVENT_MASK
                | java.awt.AWTEvent.WINDOW_EVENT_MASK);
    }

    private static String idName(int id) {
        return switch (id) {
            case java.awt.event.MouseEvent.MOUSE_CLICKED -> "CLICKED";
            case java.awt.event.MouseEvent.MOUSE_PRESSED -> "PRESSED";
            case java.awt.event.MouseEvent.MOUSE_RELEASED -> "RELEASED";
            case java.awt.event.MouseEvent.MOUSE_MOVED -> "MOVED";
            case java.awt.event.MouseEvent.MOUSE_ENTERED -> "ENTERED";
            case java.awt.event.MouseEvent.MOUSE_EXITED -> "EXITED";
            case java.awt.event.MouseEvent.MOUSE_DRAGGED -> "DRAGGED";
            case java.awt.event.MouseEvent.MOUSE_WHEEL -> "WHEEL";
            default -> "id" + id;
        };
    }

    /** VK codes currently pressed, so we can release them all on blur/reset. */
    private final Set<Integer> heldKeys = ConcurrentHashMap.newKeySet();
    /** Mouse buttons currently held. */
    private final Set<Integer> heldButtons = ConcurrentHashMap.newKeySet();

    // ---------------------------------------------------------------- mouse

    void mouse(Map<String, Object> msg) {
        String action = String.valueOf(msg.get("action"));
        int x = intOf(msg.get("x"));
        int y = intOf(msg.get("y"));
        int button = intOf(msg.get("button"));
        int clickCount = Math.max(1, intOf(msg.get("clicks")));
        int jsMods = intOf(msg.get("mods"));
        int mods = javaMods(jsMods);
        double dy = doubleOf(msg.get("dy"));

        switch (action) {
            case "move" -> onEdt(() -> {
                Component c = componentAt(x, y);
                // Real AWT delivers MOUSE_DRAGGED while a button is held down;
                // dispatching MOUSE_MOVED during a drag would never fire
                // mouseDragged listeners.
                int id = heldButtons.isEmpty() ? MouseEvent.MOUSE_MOVED : MouseEvent.MOUSE_DRAGGED;
                if (DEBUG) {
                    System.out.println("[debug] mouse " + (id == MouseEvent.MOUSE_DRAGGED ? "drag" : "move")
                            + " -> " + describe(c) + " at (" + x + "," + y + ")");
                }
                if (c != null) {
                    c.dispatchEvent(mouseEvent(c, id, x, y, mods, 0, 0));
                }
            });
            case "press" -> onEdt(() -> {
                Component c = componentAt(x, y);
                if (DEBUG) {
                    System.out.println("[debug] mouse press -> " + describe(c) + " at (" + x + "," + y + ")");
                }
                if (c != null) {
                    heldButtons.add(button);
                    int btn = awtButton(button);
                    c.dispatchEvent(mouseEvent(c, MouseEvent.MOUSE_PRESSED, x, y,
                            javaMouseMods(jsMods, btn), clickCount, btn));
                    requestFocusFor(c);
                    if (DEBUG) {
                        System.out.println("[debug]   focusOwner after press = "
                                + describe(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()));
                    }
                }
            });
            case "release" -> onEdt(() -> {
                Component c = componentAt(x, y);
                heldButtons.remove(button);
                if (DEBUG) {
                    System.out.println("[debug] mouse release -> " + describe(c) + " at (" + x + "," + y + ")");
                }
                if (c != null) {
                    int btn = awtButton(button);
                    c.dispatchEvent(mouseEvent(c, MouseEvent.MOUSE_RELEASED, x, y,
                            javaMouseMods(jsMods, btn), clickCount, btn));
                }
            });
            case "wheel" -> onEdt(() -> {
                Component c = componentAt(x, y);
                if (c != null) {
                    c.dispatchEvent(wheelEvent(c, x, y, mods, dy));
                }
            });
            case "releaseAll" -> onEdt(this::releaseAll);
            default -> {
                // unknown action
            }
        }
    }

    private MouseEvent mouseEvent(Component target, int id, int screenX, int screenY,
                                  int mods, int clickCount, int button) {
        Point local = toLocal(target, screenX, screenY);
        return new MouseEvent(target, id, System.currentTimeMillis(), mods,
                local.x, local.y, clickCount, false /*popupTrigger*/, button);
    }

    private MouseWheelEvent wheelEvent(Component target, int screenX, int screenY, int mods, double deltaY) {
        Point local = toLocal(target, screenX, screenY);
        int rotation = wheelRotation(deltaY);
        return new MouseWheelEvent(target, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(), mods,
                local.x, local.y, 0, false /*popupTrigger*/,
                MouseWheelEvent.WHEEL_UNIT_SCROLL, 1 /*scrollAmount per notch*/, rotation);
    }

    /**
     * Browser deltaY is positive when scrolling down (content moves up).
     * MouseWheelEvent wheelRotation follows the same convention: positive
     * rotation scrolls the view towards its end (downwards).
     */
    private static int wheelRotation(double deltaY) {
        int r = (int) Math.round(deltaY / 53.0); // ~3 lines per notch, like a physical wheel
        return r == 0 ? (int) Math.signum(deltaY) : r;
    }

    // --------------------------------------------------------------- keyboard

    void key(Map<String, Object> msg) {
        String action = String.valueOf(msg.get("action"));
        String code = str(msg.get("code"));
        String keyChar = str(msg.get("key"));
        int mods = javaMods(intOf(msg.get("mods")));
        int vk = KeyMap.toVkCode(code, keyChar);
        if (vk <= 0) {
            return;
        }

        if ("press".equals(action)) {
            heldKeys.add(vk);
        } else if ("release".equals(action)) {
            heldKeys.remove(vk);
        } else if ("releaseAll".equals(action)) {
            onEdt(this::releaseAll);
            return;
        } else {
            return;
        }

        final boolean pressed = "press".equals(action);
        final char ch = (pressed && keyChar != null && keyChar.length() == 1)
                ? keyChar.charAt(0)
                : KeyEvent.CHAR_UNDEFINED;

        onEdt(() -> {
            Component target = keyTarget();
            if (DEBUG) {
                System.out.println("[debug] key " + (pressed ? "press" : "release")
                        + " vk=" + vk + " char=" + (int) ch + " -> " + describe(target));
            }
            if (target == null) {
                return;
            }
            KeyEvent e = new KeyEvent(target,
                    pressed ? KeyEvent.KEY_PRESSED : KeyEvent.KEY_RELEASED,
                    System.currentTimeMillis(), mods, vk, ch, KeyEvent.KEY_LOCATION_STANDARD);
            target.dispatchEvent(e);
            // The native event pump synthesizes KEY_TYPED between pressed and
            // released; direct dispatchEvent does not. Text insertion (and
            // anything else listening for keyTyped) needs it explicitly.
            if (pressed && ch != KeyEvent.CHAR_UNDEFINED
                    && (mods & (InputEvent.CTRL_MASK | InputEvent.ALT_MASK | InputEvent.META_MASK)) == 0) {
                // KEY_TYPED requires KEY_LOCATION_UNKNOWN (the constructor enforces it).
                target.dispatchEvent(new KeyEvent(target, KeyEvent.KEY_TYPED,
                        System.currentTimeMillis(), 0, KeyEvent.VK_UNDEFINED, ch,
                        KeyEvent.KEY_LOCATION_UNKNOWN));
            }
        });
    }

    /**
     * Without a window manager there is no X-level input focus, and some
     * components' internal click-to-focus paths do not stick. Mirror what
     * real focus would do: after a press, move the logical focus owner to
     * the clicked component when it is focusable (requestFocusInWindow is
     * the API that provably works without a WM).
     */
    private void requestFocusFor(Component c) {
        if (c == null || !c.isFocusable() || !c.isShowing() || !c.isEnabled()) {
            return;
        }
        KeyboardFocusManager kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        if (kfm.getFocusOwner() != c) {
            c.requestFocusInWindow();
        }
    }

    private Component keyTarget() {
        Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        if (focusOwner != null && focusOwner.isShowing() && focusOwner.isEnabled()) {
            return focusOwner;
        }
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.isActive()) {
                return w;
            }
        }
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w instanceof java.awt.Frame) {
                return w;
            }
        }
        return null;
    }

    void releaseAll() {
        for (Integer vk : heldKeys) {
            Component target = keyTarget();
            if (target != null) {
                target.dispatchEvent(new KeyEvent(target, KeyEvent.KEY_RELEASED,
                        System.currentTimeMillis(), 0, vk, KeyEvent.CHAR_UNDEFINED,
                        KeyEvent.KEY_LOCATION_STANDARD));
            }
        }
        heldKeys.clear();
        heldButtons.clear();
    }

    // -------------------------------------------------------------- targeting

    /**
     * Find the deepest Swing component under the given screen coordinates.
     * When several windows overlap (e.g. a dialog over the main frame) the
     * smallest component wins, which approximates top-most-window semantics.
     */
    private Component componentAt(int screenX, int screenY) {
        Component best = null;
        long bestArea = Long.MAX_VALUE;
        for (Window w : Window.getWindows()) {
            if (!w.isShowing()) {
                continue;
            }
            Point origin = w.getLocationOnScreen();
            int lx = screenX - origin.x;
            int ly = screenY - origin.y;
            if (lx < 0 || ly < 0 || lx >= w.getWidth() || ly >= w.getHeight()) {
                continue;
            }
            Component c = deepestAt(w, lx, ly);
            if (c == null || !c.isShowing()) {
                c = w;
            }
            long area = (long) c.getWidth() * c.getHeight();
            if (area < bestArea) {
                best = c;
                bestArea = area;
            }
        }
        return best;
    }

    /**
     * Recursive descent into the component tree (coordinates relative to the
     * given container) returning the top-most, deepest visible component that
     * contains the point. Children are visited top-most first: for ordinary
     * containers that is reverse child-array order, but a JLayeredPane paints
     * (and hit-tests) by layer stack, so its children must be sorted by layer.
     */
    private Component deepestAt(java.awt.Container container, int lx, int ly) {
        java.util.List<Component> children =
                new java.util.ArrayList<>(java.util.Arrays.asList(container.getComponents()));
        if (container instanceof javax.swing.JLayeredPane layered) {
            java.util.Map<Component, Integer> arrayPos = new java.util.IdentityHashMap<>();
            for (int i = 0; i < children.size(); i++) {
                arrayPos.put(children.get(i), i);
            }
            children.sort((a, b) -> {
                int la = layerValue(layered, a);
                int lb = layerValue(layered, b);
                if (la != lb) {
                    return Integer.compare(la, lb);
                }
                return Integer.compare(arrayPos.get(a), arrayPos.get(b));
            });
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            Component child = children.get(i);
            if (!child.isShowing()) {
                continue;
            }
            java.awt.Rectangle b = child.getBounds();
            if (!b.contains(lx, ly)) {
                continue;
            }
            Component deeper = (child instanceof java.awt.Container cont)
                    ? deepestAt(cont, lx - b.x, ly - b.y)
                    : null;
            return deeper != null ? deeper : child;
        }
        return null;
    }

    private static int layerValue(javax.swing.JLayeredPane lp, Component c) {
        Integer layer = lp.getLayer(c);
        return layer == null ? 0 : layer;
    }

    /**
     * JS MouseEvent.button (0=left, 1=middle, 2=right) -> AWT button number.
     * The MouseEvent constructor takes a button NUMBER (BUTTON1=1, BUTTON2=2,
     * BUTTON3=3), not a mask; the masks belong to the modifiers parameter.
     * JS 0 would mean NOBUTTON, which makes every button listener ignore the
     * event.
     */
    private static int awtButton(int jsButton) {
        return switch (jsButton) {
            case 1 -> MouseEvent.BUTTON2;
            case 2 -> MouseEvent.BUTTON3;
            default -> MouseEvent.BUTTON1;
        };
    }

    /**
     * Full modifier mask for a mouse event: classic key masks (for legacy
     * listeners) plus extended masks (what getModifiersEx reports), including
     * the changed button. Native events carry both families; passing only the
     * classic ones would leave getModifiersEx() empty for plain clicks.
     */
    private static int javaMouseMods(int jsMods, int awtButtonNumber) {
        int m = javaMods(jsMods);
        if ((jsMods & 8) != 0) {
            m |= InputEvent.SHIFT_DOWN_MASK;
        }
        if ((jsMods & 2) != 0) {
            m |= InputEvent.CTRL_DOWN_MASK;
        }
        if ((jsMods & 1) != 0) {
            m |= InputEvent.ALT_DOWN_MASK;
        }
        if ((jsMods & 4) != 0) {
            m |= InputEvent.META_DOWN_MASK;
        }
        switch (awtButtonNumber) {
            case MouseEvent.BUTTON1 -> m |= InputEvent.BUTTON1_DOWN_MASK;
            case MouseEvent.BUTTON2 -> m |= InputEvent.BUTTON2_DOWN_MASK;
            case MouseEvent.BUTTON3 -> m |= InputEvent.BUTTON3_DOWN_MASK;
            default -> { /* no button */ }
        }
        return m;
    }

    private Point toLocal(Component c, int screenX, int screenY) {
        Point p = c.getLocationOnScreen();
        return new Point(screenX - p.x, screenY - p.y);
    }

    private void onEdt(Runnable r) {
        SwingUtilities.invokeLater(r);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * JS KeyboardEvent.modifiers bitfield -> AWT classic modifier mask.
     * The AWT event constructors convert classic masks to the extended
     * _DOWN_MASK model automatically (getModifiersEx).
     * JS bits: 1=Alt, 2=Ctrl, 4=Meta, 8=Shift.
     * AWT: ALT_MASK=8, CTRL_MASK=2, META_MASK=4, SHIFT_MASK=1.
     */
    private static int javaMods(int jsMods) {
        int m = 0;
        if ((jsMods & 1) != 0) {
            m |= InputEvent.ALT_MASK;
        }
        if ((jsMods & 2) != 0) {
            m |= InputEvent.CTRL_MASK;
        }
        if ((jsMods & 4) != 0) {
            m |= InputEvent.META_MASK;
        }
        if ((jsMods & 8) != 0) {
            m |= InputEvent.SHIFT_MASK;
        }
        return m;
    }

    private static int intOf(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    private static double doubleOf(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String describe(Component c) {
        if (c == null) {
            return "null";
        }
        Point p = c.getLocationOnScreen();
        return c.getClass().getSimpleName() + "@" + p.getX() + "," + p.getY()
                + " size=" + c.getWidth() + "x" + c.getHeight();
    }
}