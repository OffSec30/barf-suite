package barfsuite.ui;

import barfsuite.core.SuiteContext;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The command palette behind the {@code >_} icon (and Ctrl+K): a search box
 * over every place in the suite. Rows are "Go to <tool>" and "Go to <tool> >
 * <sub-tab>" navigation entries, and one entry per Settings page that opens
 * Settings there. Typing filters; Enter or a click runs the row; Escape closes.
 */
public final class CommandPalette {

    private CommandPalette() {}

    /** One row: what it says, which kind it is, and what it does. */
    public record Entry(String text, boolean settings, Runnable action, String hotkey) {}

    /**
     * Show the palette beneath {@code anchor}.
     * @param tools   tool name -> its inner tab titles (empty list for a single-view tool)
     * @param goTo    navigates to a tool, and optionally one of its inner tabs
     */
    public static void show(Component anchor, SuiteContext ctx, java.util.Map<String, List<String>> tools,
                            java.util.function.BiConsumer<String, String> goTo) {
        List<Entry> entries = new ArrayList<>();
        for (var e : tools.entrySet()) {
            String tool = Lang.toolLabel(e.getKey());
            entries.add(new Entry(Lang.t("Go to ", "Ir para ") + tool, false, () -> goTo.accept(e.getKey(), null), hotkeyFor(e.getKey())));
            for (String sub : e.getValue())
                entries.add(new Entry(Lang.t("Go to ", "Ir para ") + tool + " > " + sub, false, () -> goTo.accept(e.getKey(), sub), null));
        }
        Window owner = anchor == null ? null : SwingUtilities.getWindowAncestor(anchor);
        for (String path : settingsPaths())
            entries.add(new Entry(SettingsDialog.displayPath(path), true, () -> SettingsDialog.open(owner, ctx, path), null));

        final JWindow w = new JWindow(owner);
        JTextField search = Ui.field("");
        search.putClientProperty("JTextField.placeholderText", Lang.t("Type to search actions and settings",
                "Digite para pesquisar ações e configurações"));
        DefaultListModel<Entry> model = new DefaultListModel<>();
        JList<Entry> list = new JList<>(model);
        list.setFont(Ui.PLAIN);
        // One row's height, 30px at the usual 13px, growing with the font.
        list.setFixedCellHeight(Ui.tall(28));
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean f) {
                super.getListCellRendererComponent(l, "", i, sel, f);
                Entry en = (Entry) v;
                setIcon(en.settings() ? Glyphs.gear(16, sel ? Color.WHITE : Theme.ICON) : Glyphs.arrow(16, sel ? Color.WHITE : Theme.ICON, 0));
                setIconTextGap(10);
                // The quiet parts of the row take the theme's own muted text.
                String quiet = sel ? String.format("#%06x", Theme.TEXT.getRGB() & 0xFFFFFF)
                                   : String.format("#%06x", Theme.MUTED.getRGB() & 0xFFFFFF);
                String bold = en.text();
                int gt = bold.indexOf(" > ");
                String html = gt < 0 ? bold : bold.substring(0, gt) + " <span style='color:" + quiet + "'>&gt; " + bold.substring(gt + 3) + "</span>";
                String goPrefix = Lang.t("Go to ", "Ir para ");
                if (!en.settings() && bold.startsWith(goPrefix)) html = goPrefix + "<b>" + html.substring(goPrefix.length()) + "</b>";
                setText("<html><table width='100%' cellpadding='0'><tr><td>" + html + "</td><td align='right' style='color:"
                        + quiet + "'>" + (en.hotkey() == null ? "" : en.hotkey()) + "</td></tr></table></html>");
                setBorder(Ui.pad(2, 10, 2, 10));
                return this;
            }
        });
        Consumer<String> filter = q -> {
            model.clear();
            String n = q == null ? "" : q.strip().toLowerCase();
            for (Entry en : entries) if (n.isEmpty() || en.text().toLowerCase().contains(n)) model.addElement(en);
            if (model.size() > 0) list.setSelectedIndex(0);
        };
        filter.accept("");
        Runnable run = () -> {
            Entry en = list.getSelectedValue();
            w.dispose();
            if (en != null) SwingUtilities.invokeLater(en.action());
        };
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filter.accept(search.getText()); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filter.accept(search.getText()); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filter.accept(search.getText()); }
        });
        search.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_ESCAPE -> w.dispose();
                    case KeyEvent.VK_ENTER -> run.run();
                    case KeyEvent.VK_DOWN -> { int i = Math.min(model.size() - 1, list.getSelectedIndex() + 1); list.setSelectedIndex(i); list.ensureIndexIsVisible(i); }
                    case KeyEvent.VK_UP -> { int i = Math.max(0, list.getSelectedIndex() - 1); list.setSelectedIndex(i); list.ensureIndexIsVisible(i); }
                    default -> { }
                }
            }
        });
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                // locationToIndex returns the nearest row even past the last
                // one; only a click inside that row's own bounds runs it.
                int i = list.locationToIndex(e.getPoint());
                Rectangle r = i < 0 ? null : list.getCellBounds(i, i);
                if (r != null && r.contains(e.getPoint())) run.run();
            }
        });
        JPanel root = new JPanel(new BorderLayout(0, 4));
        root.setBackground(Theme.BG);
        root.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.BORDER), Ui.pad(8, 8, 8, 8)));
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setOpaque(false);
        top.add(new JLabel(Glyphs.search(16, Theme.ICON)), BorderLayout.WEST);
        top.add(search, BorderLayout.CENTER);
        root.add(top, BorderLayout.NORTH);
        JScrollPane sp = Ui.scroll(list);
        sp.setPreferredSize(new Dimension(Ui.em(640), Ui.em(400)));
        root.add(sp, BorderLayout.CENTER);
        w.setContentPane(root);
        w.pack();
        Point p = anchor == null ? new Point(100, 100) : anchor.getLocationOnScreen();
        if (anchor != null) p.translate(anchor.getWidth() - w.getWidth(), anchor.getHeight() + 4);
        // Keep the palette on the screen it was summoned from: at larger fonts
        // its packed height can pass the screen's bottom edge.
        java.awt.Rectangle gc = w.getGraphicsConfiguration() != null
                ? w.getGraphicsConfiguration().getBounds() : new java.awt.Rectangle(0, 0, 9999, 9999);
        p.x = Math.max(gc.x, Math.min(p.x, gc.x + gc.width - w.getWidth()));
        p.y = Math.max(gc.y, Math.min(p.y, gc.y + gc.height - w.getHeight()));
        w.setLocation(p);
        // ESC/Enter work with the focus anywhere inside the palette: the
        // search field's own bindings die when the list takes the focus.
        javax.swing.JRootPane rp = w.getRootPane();
        rp.registerKeyboardAction(e -> w.dispose(),
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        rp.registerKeyboardAction(e -> run.run(),
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        w.addWindowFocusListener(new java.awt.event.WindowAdapter() {
            @Override public void windowLostFocus(java.awt.event.WindowEvent e) { w.dispose(); }
        });
        w.setVisible(true);
        search.requestFocusInWindow();
    }

    /** The row's modifier word: the palette announces the gesture each platform actually makes. */
    private static String mod() { return barfsuite.core.Os.MAC ? "Cmd" : "Ctrl"; }

    private static String hotkeyFor(String tool) {
        return switch (tool) {
            case "proxy" -> mod() + "+Shift+P";
            case "intruder" -> mod() + "+Shift+I";
            case "repeater" -> mod() + "+Shift+R";
            case "logger" -> mod() + "+Shift+L";
            case "organizer" -> mod() + "+Shift+O";
            default -> null;
        };
    }

    /** Every Settings page, as "Section > Page", in tree order. */
    public static List<String> settingsPaths() {
        return List.of(
                "Tools > Proxy", "Tools > Intruder", "Tools > Repeater", "Tools > Sequencer", "Tools > Comparer", "Tools > Browser", "Tools > Agent",
                "Project > Scope", "Project > Collaborator", "Project > Tasks", "Project > Automatic backup", "Project > Logging",
                "Sessions",
                "Network > Connections", "Network > DNS", "Network > TLS", "Network > HTTP",
                "User interface > Side panel", "User interface > Message editor", "User interface > Hotkeys", "User interface > Display",
                "Suite > REST API", "Suite > Updates", "Suite > Performance", "Suite > Temporary files location", "Suite > Startup behavior", "Suite > Shutdown behavior",
                "Extensions > Core extension settings", "Configuration library");
    }
}
