package barfsuite.ui;

import barfsuite.core.Debug;

import java.awt.AWTEvent;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

/**
 * Under --debug, traces the key events the application receives and the
 * component that holds the focus when they arrive. A desktop whose input
 * handling keeps keys from reaching a window (compositor input quirks, modal
 * loops, focus oddities) looks identical to a broken field; this log tells
 * those apart: no "kbd" lines at all means the keys never reached the
 * application, lines naming another component mean the focus moved away.
 *
 * <p>The char of every event is logged as hex, not just for KEY_TYPED: the
 * XAWT peer hands KEY_PRESSED the same converted char it would use for
 * KEY_TYPED, so a press logging U+FFFF (CHAR_UNDEFINED) with no typed line
 * after it means the toolkit failed the keysym-to-Unicode conversion and the
 * typed event was never generated (XWindow.handleKeyPress only posts
 * KEY_TYPED when the converted code point is positive). A correct pair
 * press+typed with the same hex char, while the field stays empty, means the
 * toolkit is fine and the application ate the event.
 *
 * <p>The banner also logs the environment the session ran under (user,
 * vendor, toolkit, locale, XMODIFIERS, DISPLAY) and, via reflection, the two
 * XToolkit fields behind XAWT's keysym lookup, awt_UseXKB_Calls and
 * awt_XKBDescPtr. kbdDesc=0x0 makes every keysym lookup return NoSymbol, so
 * reading it turns the leading hypothesis into a direct measurement. Reflection
 * needs --add-opens java.desktop/sun.awt.X11=ALL-UNNAMED on the JVM; without
 * it the banner says so and the rest of the trace is unaffected.
 */
final class KbdTrace {

    private KbdTrace() {}

    private static int lastPressKeyCode = -1;
    private static long lastPressWhen = 0;

    static void install() {
        banner();
        Toolkit.getDefaultToolkit().addAWTEventListener(new AWTEventListener() {
            @Override public void eventDispatched(AWTEvent ev) {
                if (!(ev instanceof KeyEvent e)) return;
                String kind = switch (e.getID()) {
                    case KeyEvent.KEY_TYPED -> "typed";
                    case KeyEvent.KEY_PRESSED -> "press";
                    case KeyEvent.KEY_RELEASED -> "release";
                    default -> "id" + e.getID();
                };
                java.awt.Component focus = java.awt.KeyboardFocusManager
                        .getCurrentKeyboardFocusManager().getFocusOwner();
                String where = focus == null ? "null"
                        : focus.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(focus))
                        + " in '" + windowTitle(focus) + "'";
                String srcName = e.getSource() == null ? "null"
                        : e.getSource().getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(e.getSource()));
                char c = e.getKeyChar();
                String ch = c == KeyEvent.CHAR_UNDEFINED
                        ? "U+FFFF(UNDEF)"
                        : String.format("U+%04X", (int) c) + (c >= 0x20 && c != 0x7F ? "('" + c + "')" : "");
                String prev = "";
                if (e.getID() == KeyEvent.KEY_PRESSED) {
                    lastPressKeyCode = e.getKeyCode();
                    lastPressWhen = e.getWhen();
                } else if (kind.equals("typed")) {
                    prev = " after=" + KeyEvent.getKeyText(lastPressKeyCode)
                            + "+" + (e.getWhen() - lastPressWhen) + "ms";
                }
                Debug.log("kbd " + kind + " char=" + ch + " code=" + e.getKeyCode()
                        + " loc=" + e.getKeyLocation()
                        + " mod=" + InputEvent.getModifiersExText(e.getModifiersEx())
                        + (e.isConsumed() ? " consumed" : "")
                        + prev
                        + " focus=" + where + " src=" + srcName);
            }
        }, AWTEvent.KEY_EVENT_MASK);
    }

    /** The title of the window holding this component, or "" when there is none. */
    private static String windowTitle(java.awt.Component c) {
        java.awt.Window w = c instanceof java.awt.Window win ? win : javax.swing.SwingUtilities.getWindowAncestor(c);
        if (w instanceof java.awt.Frame f) return f.getTitle();
        if (w instanceof java.awt.Dialog d) return d.getTitle();
        return "";
    }

    /** The environment the session runs under, once, before any key line. */
    private static void banner() {
        Debug.log("kbd env: user=" + System.getProperty("user.name")
                + " java=" + System.getProperty("java.version") + "/" + System.getProperty("java.vendor")
                + " toolkit=" + java.awt.Toolkit.getDefaultToolkit().getClass().getName()
                + " locale=" + java.util.Locale.getDefault()
                + " DISPLAY=" + System.getenv("DISPLAY")
                + " XMODIFIERS=" + System.getenv("XMODIFIERS")
                + " GTK_IM_MODULE=" + System.getenv("GTK_IM_MODULE")
                + " QT_IM_MODULE=" + System.getenv("QT_IM_MODULE")
                + " LANG=" + System.getenv("LANG")
                + " LC_ALL=" + System.getenv("LC_ALL"));
        try {
            Class<?> xtk = Class.forName("sun.awt.X11.XToolkit");
            java.lang.reflect.Field calls = xtk.getDeclaredField("awt_UseXKB_Calls");
            java.lang.reflect.Field desc = xtk.getDeclaredField("awt_XKBDescPtr");
            calls.setAccessible(true);
            desc.setAccessible(true);
            Debug.log("kbd env: XToolkit.awt_UseXKB_Calls=" + calls.get(null)
                    + " awt_XKBDescPtr=0x" + Long.toHexString((Long) desc.get(null)));
        } catch (Throwable t) {
            Debug.log("kbd env: XToolkit XKB fields unavailable (" + t.getClass().getSimpleName()
                    + "); pass --add-opens java.desktop/sun.awt.X11=ALL-UNNAMED to read them");
        }
    }
}
