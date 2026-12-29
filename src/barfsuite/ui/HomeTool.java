package barfsuite.ui;

import javax.swing.JComponent;

/**
 * A tool whose tab leads the strip - the view the window opens on, whatever
 * order the module registered in (the console registers last, because its
 * bridges need the proxy, but its tab still comes first). The tool gets
 * init(), shutdown() and menus like any other module; only its tab position
 * is special.
 */
public interface HomeTool {
    /** The component hosted as the strip's first tab. */
    JComponent home();
}
