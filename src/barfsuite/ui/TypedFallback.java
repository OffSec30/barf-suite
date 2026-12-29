package barfsuite.ui;

import java.awt.AWTEvent;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import javax.swing.text.JTextComponent;

/**
 * Types the characters the toolkit's keysym conversion drops. On some Linux
 * desktops the peer hands KEY_PRESSED a CHAR_UNDEFINED char for every key
 * (its keysym table dies in the session), so KEY_TYPED - the event text
 * fields insert from - is never generated, and typing reads dead even though
 * shortcuts (which need only KEY_PRESSED) work. For a press with no usable
 * char and no shortcut modifiers, this maps the virtual key to its ASCII
 * character and inserts it into the focused text field directly.
 *
 * <p>The guard keeps it safe elsewhere: a healthy toolkit hands KEY_PRESSED
 * the real char, so nothing here fires and the standard KEY_TYPED path runs
 * unchanged. Composition (accents with dead keys, IME) is beyond ASCII and
 * stays a toolkit concern - this only makes plain characters typeable again.
 */
public final class TypedFallback {

    private TypedFallback() {}

    static void install() {
        Toolkit.getDefaultToolkit().addAWTEventListener(new AWTEventListener() {
            @Override public void eventDispatched(AWTEvent ev) {
                if (!(ev instanceof KeyEvent e) || e.getID() != KeyEvent.KEY_PRESSED) return;
                if (e.getKeyChar() != KeyEvent.CHAR_UNDEFINED || e.isConsumed()) return;
                int m = e.getModifiersEx();
                if ((m & (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK
                        | InputEvent.META_DOWN_MASK)) != 0) return;
                char ch = asciiOf(e.getKeyCode(), (m & InputEvent.SHIFT_DOWN_MASK) != 0);
                if (ch == 0) return;
                if (!(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                        .getFocusOwner() instanceof JTextComponent field)) return;
                field.replaceSelection(String.valueOf(ch));
            }
        }, AWTEvent.KEY_EVENT_MASK);
    }

    /** The ASCII character a virtual key names on a US layout, or 0 when none. */
    public static char asciiOf(int vk, boolean shift) {
        if (vk >= KeyEvent.VK_A && vk <= KeyEvent.VK_Z) {
            char c = (char) ('a' + (vk - KeyEvent.VK_A));
            return shift ? Character.toUpperCase(c) : c;
        }
        if (vk >= KeyEvent.VK_0 && vk <= KeyEvent.VK_9) {
            if (!shift) return (char) ('0' + (vk - KeyEvent.VK_0));
            return "!@#$%^&*()".charAt(vk - KeyEvent.VK_0);
        }
        if (vk >= KeyEvent.VK_NUMPAD0 && vk <= KeyEvent.VK_NUMPAD9) return (char) ('0' + (vk - KeyEvent.VK_NUMPAD0));
        return switch (vk) {
            case KeyEvent.VK_SPACE -> ' ';
            case KeyEvent.VK_MINUS -> shift ? '_' : '-';
            case KeyEvent.VK_EQUALS -> shift ? '+' : '=';
            case KeyEvent.VK_COMMA -> shift ? '<' : ',';
            case KeyEvent.VK_PERIOD -> shift ? '>' : '.';
            case KeyEvent.VK_SLASH -> shift ? '?' : '/';
            case KeyEvent.VK_SEMICOLON -> shift ? ':' : ';';
            case KeyEvent.VK_QUOTE -> shift ? '"' : '\'';
            case KeyEvent.VK_BACK_QUOTE -> shift ? '~' : '`';
            case KeyEvent.VK_OPEN_BRACKET -> shift ? '{' : '[';
            case KeyEvent.VK_CLOSE_BRACKET -> shift ? '}' : ']';
            case KeyEvent.VK_BACK_SLASH -> shift ? '|' : '\\';
            case KeyEvent.VK_DIVIDE -> '/';
            case KeyEvent.VK_MULTIPLY -> '*';
            case KeyEvent.VK_SUBTRACT -> '-';
            case KeyEvent.VK_ADD -> '+';
            case KeyEvent.VK_DECIMAL -> '.';
            default -> 0;
        };
    }
}
