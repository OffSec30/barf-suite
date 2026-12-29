package barfsuite.ui;

import java.awt.AWTEvent;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.WindowEvent;

/**
 * Makes the suite's windows claim keyboard focus on this desktop. Java's X11
 * toolkit advertises its windows as input=False (the globally active input
 * model: the toolkit manages focus itself), and under KDE Wayland a click on
 * such a window raises it without moving the keyboard there - so what the
 * operator types keeps landing in whatever window had focus before, and text
 * fields read dead while shortcuts and clicks work. This rewrites WM_HINTS
 * with input=True after each window opens, which tells the window manager the
 * window wants the keyboard: click-to-focus then works as on every other
 * application.
 *
 * <p>The toolkit's own state is reached by reflection, which the jar manifest
 * opens (Add-Opens: java.desktop/sun.awt.X11). Without that opening the class
 * is inert and the desktop keeps the old behavior.
 */
public final class X11InputFocus {

    private X11InputFocus() {}

    /** InputHint bit of the WM_HINTS flags (X11: InputHint = 1L<<0). */
    private static final long INPUT_HINT = 1L;

    public static void install() {
        if (!Toolkit.getDefaultToolkit().getClass().getName().contains("X11")) return;
        Toolkit.getDefaultToolkit().addAWTEventListener(new AWTEventListener() {
            @Override public void eventDispatched(AWTEvent ev) {
                if (!(ev instanceof WindowEvent we) || we.getID() != WindowEvent.WINDOW_OPENED) return;
                Window w = we.getWindow();
                // Only the suite's own windows: tooltips and popup surfaces
                // must not ask the window manager for the keyboard.
                if (w == null || !(w instanceof java.awt.Frame || w instanceof java.awt.Dialog)) return;
                // The peer and its window exist by the time the open event is
                // dispatched; run after the current dispatch so the peer is
                // fully wired.
                java.awt.EventQueue.invokeLater(() -> apply(w));
            }
        }, AWTEvent.WINDOW_EVENT_MASK);
    }

    /** Rewrites WM_HINTS input=True on one window, by reflection. */
    private static void apply(Window w) {
        try {
            java.lang.reflect.Field peerField = java.awt.Component.class.getDeclaredField("peer");
            peerField.setAccessible(true);
            Object peer = peerField.get(w);
            if (peer == null) return;
            java.lang.reflect.Method getWindow = peer.getClass().getMethod("getWindow");
            long window = (Long) getWindow.invoke(peer);
            long display = (Long) Class.forName("sun.awt.X11.XToolkit")
                    .getMethod("getDisplay").invoke(null);
            Class<?> xwm = Class.forName("sun.awt.X11.XWMHints");
            Class<?> xlib = Class.forName("sun.awt.X11.XlibWrapper");
            Object hints = xwm.getDeclaredConstructor().newInstance();
            long ptr = (Long) method(xwm, hints, "getPData");
            method(xlib, null, "XGetWMHints", display, window, ptr);
            if ((Boolean) method(xwm, hints, "get_input")) {
                method(xwm, hints, "dispose");
                return;   // already claims input: nothing to fix
            }
            method(xwm, hints, "set_input", true);
            long flags = (Long) method(xwm, hints, "get_flags");
            method(xwm, hints, "set_flags", flags | INPUT_HINT);
            method(xlib, null, "XSetWMHints", display, window, ptr);
            method(xwm, hints, "dispose");
        } catch (Throwable t) {
            barfsuite.core.Debug.log("input focus hint unavailable: " + t);
        }
    }

    /** Invokes a possibly non-public toolkit member with the arguments given. */
    private static Object method(Class<?> owner, Object target, String name, Object... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) types[i] = args[i].getClass();
        java.lang.reflect.Method m = null;
        try {
            m = owner.getMethod(name, types);
        } catch (NoSuchMethodException e) {
            for (java.lang.reflect.Method candidate : owner.getDeclaredMethods()) {
                if (!candidate.getName().equals(name) || candidate.getParameterCount() != args.length) continue;
                boolean fits = true;
                for (int i = 0; i < args.length; i++) {
                    Class<?> pt = candidate.getParameterTypes()[i];
                    if (pt == boolean.class && args[i] instanceof Boolean) continue;
                    if (pt == long.class && args[i] instanceof Long) continue;
                    if (pt != long.class && !pt.isInstance(args[i])) { fits = false; break; }
                }
                if (!fits) continue;
                m = candidate;
                break;
            }
            if (m == null) throw new NoSuchMethodException(owner.getName() + "." + name);
        }
        m.setAccessible(true);
        return m.invoke(target, args);
    }
}
