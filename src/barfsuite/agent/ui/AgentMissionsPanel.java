package barfsuite.agent.ui;

import barfsuite.agent.AgentRuntimeSupport;
import barfsuite.agent.AgentSessionService;
import barfsuite.agent.SessionMode;
import barfsuite.ui.Lang;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowFocusListener;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.prefs.Preferences;

/**
 * "Nova missão" primary action, a search filter, favourites pinned to the top
 * (persisted via prefs), FOLDERS the operator organizes missions into
 * (create/rename/delete/collapse, persisted via prefs like favourites; a
 * mission joins a folder through its row's hover button or right-click menu),
 * the date groups (Today / Yesterday / This week / Older) for missions
 * outside any folder, and one row per mission with its live-status dot, mode
 * chip and hover actions (favourite, inline rename, delete with an inline
 * "Excluir?" confirm). Footer: provider count + the settings gear.
 *
 * <p>There is no push channel for the session list in the contract, so the
 * tool window pulls {@link #refresh()} after create/delete/rename and after
 * turn-terminal events; rebuilding the rows is cheap.
 */
public final class AgentMissionsPanel extends JPanel {
    public static final long serialVersionUID = -1245887942168072194L;

    /** What the sidebar asks the tool window to do. */
    public interface Delegate {
        /** Open a mission row (id), or null for the "new mission" empty state. */
        void onOpenSession(String id);
        /** The footer gear was pressed. */
        void onOpenSettings();
    }

    private static final Preferences PREFS = Preferences.userRoot().node("barfsuite.v1");
    private static final String KEY_FAVORITES = "agent.favorites";
    private static final String KEY_FOLDERS = "agent.folders";
    /** Per-mission folder assignment: KEY_FOLDER_OF + sessionId → folder name. */
    private static final String KEY_FOLDER_OF = "agent.missionFolder.";
    private static final String KEY_CLOSED = "agent.folders.closed";
    private static final String KEY_WIDTH = "agent.missions.width";
    private static final int MIN_W = 240, MAX_W = 480, DEF_W = 300;

    private final AgentSessionService sessions;
    private final AgentRuntimeSupport support;
    private final Delegate delegate;

    private final LinkedHashSet<String> favorites = new LinkedHashSet<>();
    private final List<String> folders = new ArrayList<>();
    private final Map<String, String> missionFolder = new LinkedHashMap<>();
    private final Set<String> closedFolders = new LinkedHashSet<>();
    /** While true, an inline "new folder" editor rides above the list. */
    private boolean creatingFolder;
    /**
     * The one live inline editor (create or rename), or null when no folder
     * edit is open. Refreshes are deferred while it is set - an editor is
     * never torn down under the user's hands; the rebuild replays at the end.
     */
    private JTextField liveFolderEditor;
    /** A refresh arrived while an edit or a drag was live; replayed when it ends. */
    private boolean deferredRefresh;

    // ---- drag & drop (mouse) -------------------------------------------------------------------
    /** The row being dragged; null when no drag is under way. */
    private Row dragRow;
    /** Folder the pointer is over during a drag: a name, "" for out of folders, null = cancelled. */
    private String dragOverFolder;
    private boolean dragArmed;
    private Point dragStart;
    /** The row click right after a completed drag is swallowed - a drop is not a click. */
    private boolean suppressedClick;
    private JComponent dragGhost;
    private Component previousGlass;
    private boolean previousGlassVisible;
    private Point dragGhostPos;
    private final List<Row> rows = new ArrayList<>();
    private String activeId;
    private JScrollPane scroll;
    private final JPanel listColumn = AgentTheme.column();
    private final JLabel providerCount = AgentTheme.muted("");

    public AgentMissionsPanel(AgentSessionService sessions, AgentRuntimeSupport support, Delegate delegate) {
        this.sessions = sessions;
        this.support = support;
        this.delegate = delegate;
        loadFavorites();
        loadFolders();
        buildUi();
        refresh();
    }

    // ---- persistence ------------------------------------------------------------------------

    private void loadFavorites() {
        favorites.clear();
        String raw = PREFS.get(KEY_FAVORITES, "");
        if (raw == null || raw.isBlank()) return;
        for (String id : raw.split(",")) if (!id.isBlank()) favorites.add(id.trim());
    }

    private void saveFavorites() {
        PREFS.put(KEY_FAVORITES, String.join(",", favorites));
    }

    // ---- folders (prefs, exactly like favourites) ---------------------------------------------

    private void loadFolders() {
        folders.clear();
        closedFolders.clear();
        missionFolder.clear();
        addCsv(folders, PREFS.get(KEY_FOLDERS, ""));
        addCsv(closedFolders, PREFS.get(KEY_CLOSED, ""));
        // The per-mission folder rides its own key and survives restarts: read
        // it back, or the in-memory map and the persisted truth diverge.
        try {
            for (String k : PREFS.keys()) {
                if (!k.startsWith(KEY_FOLDER_OF)) continue;
                String f = PREFS.get(k, "");
                if (!f.isBlank()) missionFolder.put(k.substring(KEY_FOLDER_OF.length()), f);
            }
        } catch (Exception ignored) { }
    }

    private static void addCsv(Collection<String> into, String raw) {
        if (raw == null || raw.isBlank()) return;
        for (String s : raw.split(",")) {
            if (!s.isBlank()) into.add(s.trim());
        }
    }

    private void saveFolders() {
        PREFS.put(KEY_FOLDERS, String.join(",", folders));
        PREFS.put(KEY_CLOSED, String.join(",", closedFolders));
    }

    /**
     * Folder names ride a comma-joined prefs value: commas become spaces,
     * whitespace collapses and the name is trimmed/capped - a folder named
     * "Recon,  scans" lands as "Recon scans" and survives the round-trip.
     */
    static String sanitizeFolderName(String raw) {
        String s = raw == null ? "" : raw.replace(',', ' ').replaceAll("\\s+", " ").trim();
        if (s.length() > 40) s = s.substring(0, 40).trim();
        return s;
    }

    /** The persisted folder of a mission, or "" when it lives outside any folder. */
    public static String persistedFolderOf(String sessionId) {
        return sessionId == null ? "" : PREFS.get(KEY_FOLDER_OF + sessionId, "");
    }

    /** The mission's folder, or "" when it lives outside any folder. */
    private String folderOf(String id) {
        String f = missionFolder.get(id);
        return f == null ? "" : f;
    }

    private void setFolderOf(String id, String folder) {
        if (folder == null || folder.isBlank()) {
            missionFolder.remove(id);
            PREFS.remove(KEY_FOLDER_OF + id);
        } else {
            missionFolder.put(id, folder);
            PREFS.put(KEY_FOLDER_OF + id, folder);
        }
    }

    /** Adds a folder (no-op on duplicates); nothing else changes. */
    private void createFolder(String raw) {
        String name = sanitizeFolderName(raw);
        if (name.isEmpty() || folders.contains(name)) return;
        folders.add(name);
        saveFolders();
        refresh();
    }

    /** Renames a folder in place; the missions inside follow (a duplicate target merges them). */
    private void renameFolder(String oldName, String next) {
        next = sanitizeFolderName(next);
        if (next.isEmpty() || next.equals(oldName)) return;
        int i = folders.indexOf(oldName);
        if (i < 0) return;
        if (folders.contains(next)) folders.remove(i); // merge into the existing folder
        else folders.set(i, next);
        for (Map.Entry<String, String> e : missionFolder.entrySet()) {
            if (oldName.equals(e.getValue())) {
                e.setValue(next);
                PREFS.put(KEY_FOLDER_OF + e.getKey(), next);
            }
        }
        if (closedFolders.remove(oldName)) closedFolders.add(next);
        saveFolders();
        refresh();
    }

    /** Deletes a folder only - its missions stay, they just leave it. */
    private void deleteFolder(String name) {
        folders.remove(name);
        closedFolders.remove(name);
        for (Map.Entry<String, String> e : new LinkedHashMap<>(missionFolder).entrySet()) {
            if (name.equals(e.getValue())) setFolderOf(e.getKey(), null);
        }
        saveFolders();
        refresh();
    }

    /** Sidebar width, persisted. */
    public static int loadWidth() { return PREFS.getInt(KEY_WIDTH, DEF_W); }

    public static void saveWidth(int w) {
        PREFS.putInt(KEY_WIDTH, Math.max(MIN_W, Math.min(MAX_W, w)));
    }

    // ---- ui ---------------------------------------------------------------------------------

    private void buildUi() {
        setLayout(new BorderLayout());
        setBackground(AgentTheme.PANEL);
        setOpaque(true);

        JPanel header = new JPanel();
        header.setBackground(AgentTheme.PANEL);
        header.setOpaque(true);
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));

        JButton nova = AgentTheme.button(Lang.t("New mission", "Nova missão"), AgentIcons.plus(14, AgentTheme.ON_ACCENT),
                AgentTheme.BtnStyle.PRIMARY);
        nova.setAlignmentY(Component.CENTER_ALIGNMENT);
        nova.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        nova.setPreferredSize(new Dimension(Math.max(200, nova.getPreferredSize().width + 24), 30));
        nova.addActionListener(e -> delegate.onOpenSession(null));

        JButton novaFolder = AgentTheme.button("", AgentIcons.folderPlus(20, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
        novaFolder.setAlignmentY(Component.CENTER_ALIGNMENT);
        novaFolder.setMaximumSize(new Dimension(34, 30));
        novaFolder.setPreferredSize(new Dimension(34, 30));
        novaFolder.setToolTipText(Lang.t("New folder", "Nova pasta"));
        novaFolder.addActionListener(e -> {
            if (creatingFolder) return;
            creatingFolder = true;
            rebuild();
        });

        Box novaRow = Box.createHorizontalBox();
        novaRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        novaRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        novaRow.add(nova);
        novaRow.add(Box.createHorizontalStrut(6));
        novaRow.add(novaFolder);
        novaRow.add(Box.createHorizontalGlue());
        header.add(novaRow);
        header.add(Box.createVerticalStrut(8));

        JTextField search = AgentTheme.field(Lang.t("Search missions...", "Pesquisar missão..."));
        search.setAlignmentX(Component.LEFT_ALIGNMENT);
        search.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        search.getDocument().addDocumentListener(new DocumentListener() {
            private void apply() { currentFilter = search.getText(); rebuild(); }
            @Override public void insertUpdate(DocumentEvent e) { apply(); }
            @Override public void removeUpdate(DocumentEvent e) { apply(); }
            @Override public void changedUpdate(DocumentEvent e) { apply(); }
        });
        header.add(search);
        header.add(Box.createVerticalStrut(10));

        // Automations: the section stays visible, disabled, with a coming-soon badge.
        JPanel auto = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        auto.setBackground(AgentTheme.PANEL);
        auto.setOpaque(true);
        auto.setAlignmentX(Component.LEFT_ALIGNMENT);
        auto.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        JLabel autoLabel = AgentTheme.muted(Lang.t("Automations", "Automações"));
        auto.add(autoLabel);
        auto.add(AgentTheme.chip(Lang.t("soon", "em breve"), AgentTheme.FAINT));
        header.add(auto);

        add(header, BorderLayout.NORTH);

        listColumn.setBorder(BorderFactory.createEmptyBorder(2, 10, 10, 10));
        // column() comes back BG-opaque; non-opaque keeps the PANEL viewport uniform.
        listColumn.setOpaque(false);
        scroll = AgentTheme.scroll(listColumn, AgentTheme.PANEL);
        add(scroll, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.setBackground(AgentTheme.PANEL);
        footer.setOpaque(true);
        footer.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 10));
        footer.add(providerCount, BorderLayout.CENTER);
        JButton gear = AgentTheme.button("", AgentIcons.gear(15, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
        gear.setToolTipText(Lang.t("Agent settings", "Configurações do agente"));
        gear.addActionListener(e -> delegate.onOpenSettings());
        footer.add(gear, BorderLayout.EAST);
        JPanel south = new JPanel(new BorderLayout());
        south.setBackground(AgentTheme.PANEL);
        south.setOpaque(true);
        south.add(AgentTheme.hairline(), BorderLayout.NORTH);
        south.add(footer, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);
    }

    // ---- data ---------------------------------------------------------------------------------

    private record Row(String id, String title, long createdAt, String liveStatus, SessionMode mode, boolean agent) {}

    /** Pull sessions.list() and repaint the rows. No polling - callers decide when. */
    public void refresh() {
        rows.clear();
        try {
            for (Map<String, Object> m : sessions.list()) {
                String id = str(m.get("id"));
                if (id.isBlank()) continue;
                Object titleV = m.get("title");
                String title = titleV == null || String.valueOf(titleV).isBlank()
                        ? Lang.t("Untitled", "Sem título") : String.valueOf(titleV);
                rows.add(new Row(id, title, ts(m.get("createdAt")), str(m.get("liveStatus")),
                        modeOf(m.get("mode")), Boolean.TRUE.equals(m.get("isAgent"))));
            }
        } catch (RuntimeException ignore) {
            // The engine may still be booting; show what we have (nothing).
        }
        rows.sort(Comparator.comparingLong(Row::createdAt).reversed());
        refreshProviderCount();
        rebuild();
    }

    /** Set the active row without firing the delegate. */
    public void setActive(String id) {
        this.activeId = id;
        rebuild();
    }

    public String activeId() { return activeId; }

    private void refreshProviderCount() {
        int n = 0;
        try { n = support.enabledProviders().size(); } catch (RuntimeException ignore) { }
        providerCount.setText(Lang.pt()
                ? (n == 0 ? "Nenhum provedor ativo"
                          : n + " provedor" + (n == 1 ? "" : "es") + " ativo" + (n == 1 ? "" : "s"))
                : (n == 0 ? "No providers active"
                          : n + " provider" + (n == 1 ? "" : "s") + " active"));
    }

    // ---- rendering ------------------------------------------------------------------------------

    private void rebuild() {
        JScrollBar sb = scroll.getVerticalScrollBar();
        int keep = sb.getValue();

        // An open folder editor or a live drag is never torn down by a
        // refresh (a turn ending, a mode change…): the rebuild is deferred
        // and replayed when the interaction ends.
        if (liveFolderEditor != null || dragRow != null) {
            deferredRefresh = true;
            return;
        }

        listColumn.removeAll();
        String filterText = currentFilter;

        List<Row> visible = new ArrayList<>();
        for (Row r : rows) {
            if (filterText.isBlank() || r.title.toLowerCase().contains(filterText.toLowerCase())) visible.add(r);
        }

        // The empty state gives way to the folder sections when the operator
        // created folders but has no missions yet - the sidebar must show the
        // structure they are organizing INTO. A filter that matches nothing
        // keeps the "nada encontrado" message.
        boolean filtering = filterText != null && !filterText.isBlank();
        if (filtering && visible.isEmpty()) {
            listColumn.add(Box.createVerticalStrut(24));
            JLabel none = AgentTheme.muted(Lang.t("Nothing found.", "Nada encontrado."));
            none.setAlignmentX(Component.LEFT_ALIGNMENT);
            listColumn.add(AgentTheme.stretch(none));
            listColumn.add(Box.createVerticalStrut(4));
            JLabel hint = AgentTheme.faint(Lang.t("Adjust the search.", "Ajuste a pesquisa."));
            hint.setAlignmentX(Component.LEFT_ALIGNMENT);
            listColumn.add(AgentTheme.stretch(hint));
            listColumn.add(Box.createVerticalGlue());
            listColumn.revalidate();
            listColumn.repaint();
            return;
        }
        // The folder editor must open even on a brand-new sidebar with no
        // missions yet - otherwise the first folder can never be created.
        if (visible.isEmpty() && folders.isEmpty() && !creatingFolder) {
            listColumn.add(Box.createVerticalStrut(24));
            JLabel none = AgentTheme.muted(Lang.t("No missions yet", "Nenhuma missão ainda"));
            none.setAlignmentX(Component.LEFT_ALIGNMENT);
            listColumn.add(AgentTheme.stretch(none));
            listColumn.add(Box.createVerticalStrut(4));
            JLabel hint = AgentTheme.faint(Lang.t("Describe the target and begin.", "Descreva o alvo e comece."));
            hint.setAlignmentX(Component.LEFT_ALIGNMENT);
            listColumn.add(AgentTheme.stretch(hint));
            listColumn.add(Box.createVerticalGlue());
            listColumn.revalidate();
            listColumn.repaint();
            return;
        }

        // Favourites pinned first - a favourite shows here, not inside its folder.
        List<Row> favs = new ArrayList<>();
        List<Row> rest = new ArrayList<>();
        for (Row r : visible) (favorites.contains(r.id) ? favs : rest).add(r);

        if (!favs.isEmpty()) {
            listColumn.add(sectionHeader(Lang.t("Favourites", "Favoritas")));
            for (Row r : favs) listColumn.add(new RowView(r));
            listColumn.add(Box.createVerticalStrut(10));
        }

        // Inline "nova pasta" editor rides above the sections while creating.
        if (creatingFolder) listColumn.add(newFolderEditor());

        // Folders in creation order; an empty folder still shows without a
        // filter (it is the structure the operator organizes INTO) and hides
        // when a filter matches nothing inside it. Collapsed folders show
        // only the header.
        for (String f : folders) {
            List<Row> in = new ArrayList<>();
            for (Row r : rest) if (f.equals(folderOf(r.id()))) in.add(r);
            if (filtering && in.isEmpty()) continue;
            listColumn.add(new FolderHeader(f, in.size()));
            if (!closedFolders.contains(f)) for (Row r : in) listColumn.add(new RowView(r));
            listColumn.add(Box.createVerticalStrut(6));
        }

        // Missions outside any folder keep the date groups.
        List<Row> loose = new ArrayList<>();
        for (Row r : rest) if (folderOf(r.id()).isEmpty()) loose.add(r);
        LinkedHashMap<String, List<Row>> groups = new LinkedHashMap<>();
        for (String g : new String[]{"Today", "Yesterday", "This week", "Older"}) groups.put(g, new ArrayList<>());
        for (Row r : loose) groups.computeIfAbsent(AgentTheme.groupOf(r.createdAt), k -> new ArrayList<>()).add(r);
        for (Map.Entry<String, List<Row>> e : groups.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            listColumn.add(sectionHeader(groupTitle(e.getKey())));
            for (Row r : e.getValue()) listColumn.add(new RowView(r));
        }

        listColumn.add(Box.createVerticalGlue());
        listColumn.revalidate();
        listColumn.repaint();
        SwingUtilities.invokeLater(() -> sb.setValue(keep));
    }

    /**
     * Inline editor row shown while creating a folder (Enter commits, Esc or
     * the ✕ button cancels). Its maximum height is pinned - without it the
     * BoxLayout column hands the editor all the spare vertical space and it
     * renders as a giant box.
     */
    private JComponent newFolderEditor() {
        JPanel p = new JPanel(new BorderLayout(6, 0)) {
            @Override public Dimension getPreferredSize() { return new Dimension(availWidth(), 30); }
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, 30); }
        };
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(2, 2, 4, 2));
        p.add(new JLabel(AgentIcons.folderPlus(18, AgentTheme.ACCENT)), BorderLayout.WEST);
        JTextField editor = AgentTheme.field(Lang.t("folder name...", "nome da pasta..."), 0);
        editor.setFont(AgentTheme.UI_SMALL);
        liveFolderEditor = editor;
        editor.addActionListener(e -> commitNewFolder(editor));
        editor.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override public void keyPressed(java.awt.event.KeyEvent e) {
                if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) cancelNewFolder(editor);
            }
        });
        editor.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusLost(java.awt.event.FocusEvent e) { commitNewFolder(editor); }
        });
        p.add(editor, BorderLayout.CENTER);
        JButton cancel = AgentTheme.button("", AgentIcons.x(12, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
        cancel.setToolTipText(Lang.t("Cancel", "Cancelar"));
        cancel.setPreferredSize(new Dimension(22, 22));
        cancel.addActionListener(e -> cancelNewFolder(editor));
        p.add(cancel, BorderLayout.EAST);
        SwingUtilities.invokeLater(() -> { if (editor.isDisplayable()) editor.requestFocusInWindow(); });
        return p;
    }

    private void commitNewFolder(JTextField editor) {
        if (!creatingFolder) return;
        creatingFolder = false;
        liveFolderEditor = null;
        createFolder(editor.getText());
        replayIfDeferred();
    }

    private void cancelNewFolder(JTextField editor) {
        if (!creatingFolder) return;
        creatingFolder = false;
        liveFolderEditor = null;
        replayIfDeferred();
    }

    /** Replays a refresh that arrived while an edit or a drag was live. */
    private void replayIfDeferred() {
        if (!deferredRefresh) return;
        deferredRefresh = false;
        refresh();
    }

    private String currentFilter = "";

    /**
     * The date-group keys come from {@link AgentTheme#groupOf(long)} in
     * English ("Today", "Yesterday", "This week", "Older") and must stay
     * byte-identical to match it - only the header shown in the UI is
     * translated.
     */
    private static String groupTitle(String key) {
        return switch (key == null ? "" : key) {
            case "Today" -> Lang.t("Today", "Hoje");
            case "Yesterday" -> Lang.t("Yesterday", "Ontem");
            case "This week" -> Lang.t("This week", "Esta semana");
            case "Older" -> Lang.t("Older", "Anteriores");
            default -> key;
        };
    }

    private JComponent sectionHeader(String text) {
        JLabel l = new JLabel(text);
        l.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD));
        l.setForeground(AgentTheme.FAINT);
        int headH = Math.max(26, l.getPreferredSize().height + 10);
        JPanel p = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() { return new Dimension(availWidth(), headH); }
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, headH); }
        };
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(8, 2, 2, 2));
        p.add(l, BorderLayout.NORTH);
        return p;
    }

    /** Width available to a full-width row inside the scroll viewport. */
    private int availWidth() {
        for (Container p = listColumn; p != null; p = p.getParent()) {
            if (p instanceof JViewport v) return Math.max(180, v.getWidth() - 20);
        }
        return 260;
    }

    // ---- drag helpers ---------------------------------------------------------------------------

    /**
     * A floating pill on the window's glasspane that follows the cursor while
     * a row is dragged. The previous glasspane is restored on hide.
     */
    private void beginGhost(String title) {
        JRootPane rp = getRootPane();
        if (rp == null) return;
        previousGlass = rp.getGlassPane();
        boolean prevVisible = previousGlass != null && previousGlass.isVisible();
        dragGhostPos = null;
        dragGhost = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                if (dragGhostPos == null) return;
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setFont(AgentTheme.UI);
                FontMetrics fm = g2.getFontMetrics();
                int w = fm.stringWidth(title) + 24, h = 26;
                g2.setColor(AgentTheme.ACCENT);
                g2.fill(new RoundRectangle2D.Float(dragGhostPos.x, dragGhostPos.y, w, h, h, h));
                g2.setColor(AgentTheme.ON_ACCENT);
                g2.drawString(title, dragGhostPos.x + 12, dragGhostPos.y + h / 2 + fm.getAscent() / 2 - 1);
                g2.dispose();
            }
            @Override public Dimension getPreferredSize() { return new Dimension(1, 1); }
        };
        rp.setGlassPane(dragGhost);
        dragGhost.setVisible(true);
        if (previousGlass != null) previousGlass.setVisible(false);
        previousGlassVisible = prevVisible;
        Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) w.addWindowFocusListener(dragFocusWatch);
    }

    private void moveGhost(MouseEvent e) {
        if (dragGhost == null || getRootPane() == null) return;
        Component src = e.getComponent() != null ? e.getComponent() : this;
        dragGhostPos = SwingUtilities.convertPoint(src, e.getPoint(), getRootPane());
        dragGhostPos.translate(12, -13);
        dragGhost.repaint();
    }

    private void hideGhost() {
        Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) w.removeWindowFocusListener(dragFocusWatch);
        JRootPane rp = getRootPane();
        if (rp != null && dragGhost != null && dragGhost == rp.getGlassPane()) {
            rp.setGlassPane(previousGlass);
            if (previousGlass != null) previousGlass.setVisible(previousGlassVisible);
        }
        dragGhost = null;
        dragGhostPos = null;
    }

    /**
     * A drag that never sees its mouseReleased - the window lost focus mid-
     * drag - is cancelled here, or the ghost stays glued to the glasspane
     * eating every click in the app.
     */
    private final WindowFocusListener dragFocusWatch = new WindowAdapter() {
        @Override public void windowLostFocus(java.awt.event.WindowEvent e) { cancelDrag(); }
    };

    /** Tears an in-flight drag down and replays anything deferred. */
    private void cancelDrag() {
        dragArmed = false;
        dragStart = null;
        boolean wasDragging = dragRow != null;
        dragRow = null;
        dragOverFolder = null;
        hideGhost();
        replayIfDeferred();
        if (wasDragging) listColumn.repaint();
    }

    /**
     * The folder under a point in the list column: a FolderHeader's name,
     * "" for anywhere outside a folder (loose rows, date groups, whitespace),
     * or null when the pointer left the list entirely - the drop is cancelled.
     */
    private String folderUnder(Point p) {
        Component deep = SwingUtilities.getDeepestComponentAt(listColumn, p.x, p.y);
        if (deep == null) return null;
        for (Component c = deep; c != null; c = c.getParent()) {
            if (c instanceof FolderHeader h) return h.folder;
            if (c == listColumn) break;
        }
        return "";
    }

    // ---- one row -------------------------------------------------------------------------------

    private final class RowView extends JPanel {
    public static final long serialVersionUID = 4042464380995238945L;
        final Row row;
        private boolean hovered;
        private boolean confirming;
        private boolean editing;

        private JPanel mid;
        private JComponent titleSlot;
        private final JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 2));
        private final JPanel confirm = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 2));

        RowView(Row row) {
            this.row = row;
            setOpaque(false);
            setLayout(new BorderLayout(8, 0));
            setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setAlignmentX(Component.LEFT_ALIGNMENT);

            Color tone = statusColor(row.liveStatus);
            boolean pulse = "running".equals(row.liveStatus);
            JLabel dot = new JLabel(AgentTheme.liveDot(tone, pulse));
            dot.setVerticalAlignment(SwingConstants.TOP);
            dot.setBorder(BorderFactory.createEmptyBorder(5, 0, 0, 0));
            add(dot, BorderLayout.WEST);

            mid = new JPanel();
            mid.setOpaque(false);
            mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
            titleSlot = buildTitle();
            titleSlot.setAlignmentX(Component.LEFT_ALIGNMENT);
            mid.add(titleSlot);

            JPanel meta = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
            meta.setOpaque(false);
            meta.setAlignmentX(Component.LEFT_ALIGNMENT);
            meta.setMaximumSize(new Dimension(Integer.MAX_VALUE, AgentTheme.UI_SMALL.getSize() + 5));
            JLabel status = new JLabel(statusLabel(row.liveStatus));
            status.setFont(AgentTheme.UI_SMALL);
            status.setForeground(tone);
            meta.add(status);
            JLabel when = new JLabel("· " + AgentTheme.relativeTime(row.createdAt));
            when.setFont(AgentTheme.UI_SMALL);
            when.setForeground(AgentTheme.FAINT);
            meta.add(when);
            if (row.agent) meta.add(new JLabel(AgentIcons.bolt(12, AgentTheme.ACCENT)));
            mid.add(meta);
            add(mid, BorderLayout.CENTER);

            JPanel east = new JPanel();
            east.setOpaque(false);
            east.setLayout(new BoxLayout(east, BoxLayout.Y_AXIS));
            JComponent chip = AgentTheme.modeChip(row.mode);
            chip.setAlignmentX(Component.RIGHT_ALIGNMENT);
            east.add(chip);

            actions.setOpaque(false);
            actions.setAlignmentX(Component.RIGHT_ALIGNMENT);
            actions.setVisible(false);
            boolean fav = favorites.contains(row.id);
            JButton star = AgentTheme.button("", fav ? AgentIcons.starFill(14, AgentTheme.WARN) : AgentIcons.star(14, AgentTheme.MUTED),
                    AgentTheme.BtnStyle.PLAIN);
            star.setToolTipText(fav ? Lang.t("Remove from favourites", "Remover dos favoritos")
                    : Lang.t("Add to favourites", "Favoritar"));
            star.addActionListener(e -> toggleFavorite());
            JButton pencil = AgentTheme.button("", AgentIcons.pencil(14, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
            pencil.setToolTipText(Lang.t("Rename", "Renomear"));
            pencil.addActionListener(e -> beginEdit());
            // Right-click on the row and this button open the same "move to
            // folder" menu, refilled on every show (folders may have changed).
            final JPopupMenu moveMenu = new JPopupMenu();
            moveMenu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { fillMoveMenu(moveMenu); }
                @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
                @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
            });
            setComponentPopupMenu(moveMenu);
            JButton folderBtn = AgentTheme.button("", AgentIcons.folder(14, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
            folderBtn.setToolTipText(Lang.t("Move to folder", "Mover para pasta"));
            folderBtn.addActionListener(e -> moveMenu.show(folderBtn, 0, folderBtn.getHeight() + 2));
            JButton trash = AgentTheme.button("", AgentIcons.trash(14, AgentTheme.ERROR), AgentTheme.BtnStyle.PLAIN);
            trash.setToolTipText(Lang.t("Delete", "Excluir"));
            trash.addActionListener(e -> beginConfirm());
            for (JButton b : new JButton[]{star, pencil, folderBtn, trash}) {
                b.setPreferredSize(new Dimension(20, 20));
                actions.add(b);
            }
            east.add(actions);

            confirm.setOpaque(false);
            confirm.setAlignmentX(Component.RIGHT_ALIGNMENT);
            confirm.setVisible(false);
            JLabel q = new JLabel(Lang.t("Delete?", "Excluir?"));
            q.setFont(AgentTheme.UI_SMALL);
            q.setForeground(AgentTheme.TEXT);
            confirm.add(q);
            JButton ok = AgentTheme.button("", AgentIcons.check(14, AgentTheme.OK), AgentTheme.BtnStyle.PLAIN);
            ok.setToolTipText(Lang.t("Confirm delete", "Confirmar exclusão"));
            ok.addActionListener(e -> doDelete());
            JButton no = AgentTheme.button("", AgentIcons.x(14, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
            no.setToolTipText(Lang.t("Cancel", "Cancelar"));
            no.addActionListener(e -> endConfirm());
            for (JButton b : new JButton[]{ok, no}) {
                b.setPreferredSize(new Dimension(20, 20));
                confirm.add(b);
            }
            east.add(confirm);
            add(east, BorderLayout.EAST);

            MouseAdapter hover = new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) {
                    if (dragRow != null) return; // highlight belongs to the drop target while dragging
                    hovered = true; syncActions(); repaint();
                }
                @Override public void mouseExited(MouseEvent e) {
                    // Crossing between our own children (and the strip appearing
                    // under a resting pointer) fires EXIT with the pointer still
                    // inside - clearing the hover would hide the strip, reflow the
                    // row and re-enter: an endless flicker where a click lands while
                    // the buttons are hidden. Only a real exit clears the hover.
                    if (RowView.this.getMousePosition(true) != null) return;
                    hovered = false; syncActions(); repaint();
                }
                @Override public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isRightMouseButton(e)) return; // the popup menu handles it
                    if (suppressedClick) { suppressedClick = false; return; } // a drop is not a click
                    delegate.onOpenSession(row.id);
                }
            };
            addMouseListener(hover);
            mid.addMouseListener(hover);
            east.addMouseListener(hover);

            // Keyboard parity with the click: focus the row, ENTER/SPACE opens
            // the mission, and the action strip shows while the row holds the
            // focus (hover alone only follows the pointer).
            setFocusable(true);
            addKeyListener(new java.awt.event.KeyAdapter() {
                @Override public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ENTER || e.getKeyCode() == KeyEvent.VK_SPACE) {
                        if (editing || confirming) return;
                        delegate.onOpenSession(row.id);
                        e.consume();
                    }
                }
            });
            addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusGained(java.awt.event.FocusEvent e) {
                    hovered = true; syncActions(); repaint();
                }
                @Override public void focusLost(java.awt.event.FocusEvent e) {
                    hovered = false; syncActions(); repaint();
                }
            });

            // Drag the row with the mouse: past an 8px threshold a ghost pill
            // follows the cursor, folder headers highlight as the pointer
            // crosses them, and the drop moves the row into that folder - or
            // out of folders when it lands anywhere else in the list.
            MouseAdapter drag = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    if (e.getButton() != MouseEvent.BUTTON1 || editing) return;
                    Component deep = SwingUtilities.getDeepestComponentAt(RowView.this, e.getX(), e.getY());
                    for (Component c = deep; c != null; c = c.getParent()) if (c instanceof JButton) return;
                    dragStart = e.getPoint();
                    dragArmed = true;
                }
                @Override public void mouseDragged(MouseEvent e) {
                    if (!dragArmed) return;
                    if (dragRow == null) {
                        if (dragStart == null || dragStart.distance(e.getPoint()) < 8) return;
                        dragRow = row;
                        beginGhost(row.title);
                        setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                    }
                    moveGhost(e);
                    dragOverFolder = folderUnder(SwingUtilities.convertPoint(RowView.this, e.getPoint(), listColumn));
                    listColumn.repaint(); // headers paint their own highlight from dragOverFolder
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (!dragArmed) return;
                    dragArmed = false;
                    dragStart = null;
                    if (dragRow == null) return;
                    String target = folderUnder(SwingUtilities.convertPoint(RowView.this, e.getPoint(), listColumn));
                    boolean releasedOnRow = SwingUtilities.getDeepestComponentAt(RowView.this, e.getX(), e.getY()) != null;
                    dragRow = null;
                    dragOverFolder = null;
                    hideGhost();
                    setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    listColumn.repaint();
                    if (target == null) {                     // dropped outside the list: cancelled
                        replayIfDeferred();
                        return;
                    }
                    if (!target.equals(folderOf(row.id))) {
                        deferredRefresh = false;               // the move re-renders everything anyway
                        setFolderOf(row.id, target);            // a folder name, or "" to leave folders
                        refresh();
                    } else {
                        replayIfDeferred();
                    }
                    if (releasedOnRow) suppressedClick = true; // the release lands here as a click
                }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
            mid.addMouseListener(drag);
            mid.addMouseMotionListener(drag);
            east.addMouseListener(drag);
            east.addMouseMotionListener(drag);
        }

        private JComponent buildTitle() {
            // Plain raw text - esc() on a plain label paints literal entities, and the
            // strip shows the same title raw.
            JLabel l = new JLabel(row.title);
            l.setFont(AgentTheme.UI);
            l.setForeground(AgentTheme.TEXT);
            l.setToolTipText(row.title);
            return l;
        }

        private boolean isActive() { return row.id.equals(activeId); }

        private void syncActions() {
            actions.setVisible((hovered || isActive()) && !confirming && !editing);
            confirm.setVisible(confirming);
            revalidate();
            repaint();
        }

        private void toggleFavorite() {
            if (!favorites.remove(row.id)) favorites.add(row.id);
            saveFavorites();
            refresh();
        }

        private void beginConfirm() { confirming = true; syncActions(); }

        private void endConfirm() { confirming = false; syncActions(); }

        private void doDelete() {
            // The delete flushes the persist queue off the EDT; the sidebar
            // refresh and the empty-state switch run when it is fully gone.
            sessions.delete(row.id, () -> java.awt.EventQueue.invokeLater(() -> {
                setFolderOf(row.id, null); // the mission is gone; its folder mapping dies with it
                if (row.id.equals(activeId)) {
                    activeId = null;
                    delegate.onOpenSession(null); // back to the empty state
                }
                refresh();
            }));
        }

        /** Refills the "move to folder" menu right before it shows. */
        private void fillMoveMenu(JPopupMenu pm) {
            pm.removeAll();
            JMenuItem head = new JMenuItem(Lang.t("Move to folder", "Mover para pasta"));
            head.setEnabled(false);
            pm.add(head);
            pm.addSeparator();
            String cur = folderOf(row.id);
            JMenuItem none = new JMenuItem(Lang.t("No folder", "Sem pasta") + (cur.isEmpty() ? "  ✓" : ""));
            none.addActionListener(e -> {
                setFolderOf(row.id, null);
                refresh();
            });
            pm.add(none);
            for (String f : folders) {
                JMenuItem it = new JMenuItem(f + (f.equals(cur) ? "  ✓" : ""));
                it.addActionListener(e -> {
                    setFolderOf(row.id, f);
                    refresh();
                });
                pm.add(it);
            }
            pm.addSeparator();
            JMenuItem nova = new JMenuItem(Lang.t("New folder...", "Nova pasta..."));
            nova.addActionListener(e -> {
                String name = promptFolderName();
                if (name.isEmpty()) return;
                createFolder(name);
                setFolderOf(row.id, name);
                refresh();
            });
            pm.add(nova);
        }

        private void beginEdit() {
            editing = true;
            JTextField editor = AgentTheme.field("", 0);
            editor.setText(row.title);
            editor.setFont(AgentTheme.UI);
            editor.addActionListener(e -> commitEdit());
            editor.addKeyListener(new java.awt.event.KeyAdapter() {
                @Override public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) cancelEdit();
                }
            });
            editor.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusLost(java.awt.event.FocusEvent e) { commitEdit(); }
            });
            swapTitle(editor);
            syncActions();
            SwingUtilities.invokeLater(() -> { editor.requestFocusInWindow(); editor.selectAll(); });
        }

        private void commitEdit() {
            if (!editing) return;
            String next = titleSlot instanceof JTextField f ? f.getText().trim() : "";
            editing = false;
            swapTitle(buildTitle());
            if (!next.isEmpty() && !next.equals(row.title)) {
                try { sessions.rename(row.id, next); } catch (RuntimeException ignore) { }
                refresh();
            } else {
                repaint();
            }
        }

        private void cancelEdit() {
            editing = false;
            swapTitle(buildTitle());
            repaint();
        }

        /** Swap the title slot in place inside the mid column (label ↔ editor). */
        private void swapTitle(JComponent next) {
            int idx = mid.getComponentZOrder(titleSlot);
            if (idx >= 0) mid.remove(idx);
            titleSlot = next;
            titleSlot.setAlignmentX(Component.LEFT_ALIGNMENT);
            titleSlot.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
            mid.add(titleSlot, Math.max(0, Math.min(idx < 0 ? 0 : idx, mid.getComponentCount())));
            revalidate();
            repaint();
        }

        @Override public Dimension getPreferredSize() {
            // The height follows the text: at larger fonts the title + status
            // lines need more than the old fixed 52, which clipped the status.
            return new Dimension(availWidth(), Math.max(52, mid.getPreferredSize().height + 10));
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, Math.max(52, mid.getPreferredSize().height + 10));
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth() - 1, h = getHeight() - 1;
            Color fill = confirming ? AgentTheme.RAISED
                    : dragRow == row ? AgentTheme.TINT_ACCENT
                    : isActive() ? AgentTheme.TINT_ACCENT
                    : hovered ? AgentTheme.RAISED
                    : new Color(0, 0, 0, 0);
            if (fill.getAlpha() > 0) {
                g2.setColor(fill);
                g2.fill(new RoundRectangle2D.Float(0, 0, w, h, AgentTheme.RADIUS_SMALL, AgentTheme.RADIUS_SMALL));
            }
            if (isActive()) {
                g2.setColor(AgentTheme.ACCENT);
                g2.fill(new RoundRectangle2D.Float(0, 4, 2, h - 8, 2, 2));
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    // ---- one folder -----------------------------------------------------------------------------

    /**
     * A folder's section header: chevron + name + count. Click collapses/
     * expands (persisted); hover shows rename/delete; right-click offers the
     * same two. Deleting a folder never deletes missions - they just leave it.
     */
    private final class FolderHeader extends JPanel {
    public static final long serialVersionUID = 4042464380995238946L;
        final String folder;
        private boolean hovered;
        private boolean confirming;
        private boolean editing;
        private JComponent titleSlot;
        private JPanel mid;
        private JPanel east;
        private JButton pencilBtn;
        private final JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 2));
        private final JPanel confirm = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 2));

        FolderHeader(String folder, int count) {
            this.folder = folder;
            setOpaque(false);
            setLayout(new BorderLayout(6, 0));
            setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setAlignmentX(Component.LEFT_ALIGNMENT);

            JLabel chev = new JLabel(closedFolders.contains(folder)
                    ? AgentIcons.chevronRight(12, AgentTheme.FAINT)
                    : AgentIcons.chevronDown(12, AgentTheme.FAINT));
            chev.setMaximumSize(new Dimension(12, 18));
            add(chev, BorderLayout.WEST);

            mid = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
            mid.setOpaque(false);
            mid.add(new JLabel(AgentIcons.folder(18, AgentTheme.FAINT)));
            titleSlot = buildTitle();
            mid.add(titleSlot);
            JLabel cnt = new JLabel(String.valueOf(count));
            cnt.setFont(AgentTheme.UI_SMALL);
            cnt.setForeground(AgentTheme.FAINT);
            mid.add(cnt);
            add(mid, BorderLayout.CENTER);

            // One EAST host carries both strips - BorderLayout takes a single
            // component per region, and the header swaps them by visibility.
            east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            east.setOpaque(false);
            east.add(actions);
            east.add(confirm);
            add(east, BorderLayout.EAST);

            actions.setOpaque(false);
            actions.setVisible(false);
            pencilBtn = AgentTheme.button("", AgentIcons.pencil(14, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
            pencilBtn.setToolTipText(Lang.t("Rename folder", "Renomear pasta"));
            pencilBtn.addActionListener(e -> beginEdit());
            JButton trash = AgentTheme.button("", AgentIcons.trash(14, AgentTheme.ERROR), AgentTheme.BtnStyle.PLAIN);
            trash.setToolTipText(Lang.t("Delete folder...", "Excluir pasta..."));
            trash.addActionListener(e -> { if (!confirming) { confirming = true; sync(); } });
            for (JButton b : new JButton[]{pencilBtn, trash}) {
                b.setPreferredSize(new Dimension(22, 22));
                actions.add(b);
            }

            confirm.setOpaque(false);
            confirm.setVisible(false);
            // Same footprint as the action strip: swapping ✓/✗ in for ✎/🗑 must
            // not change the header's preferred size (a reflow would move the
            // row under a resting pointer and retrigger enter/exit).
            JButton ok = AgentTheme.button("", AgentIcons.check(14, AgentTheme.OK), AgentTheme.BtnStyle.PLAIN);
            ok.setToolTipText(Lang.t("Delete folder (missions stay, they just leave it)",
                    "Excluir pasta (as missões ficam, só saem dela)"));
            ok.addActionListener(e -> { confirming = false; deleteFolder(folder); });
            JButton no = AgentTheme.button("", AgentIcons.x(14, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
            no.setToolTipText(Lang.t("Cancel", "Cancelar"));
            no.addActionListener(e -> endConfirm());
            for (JButton b : new JButton[]{ok, no}) {
                b.setPreferredSize(new Dimension(22, 22));
                confirm.add(b);
            }

            // Reserve the strips' room permanently: hover shows/hides them inside
            // this fixed east host, so the title and count never shift and the
            // deepest component under a resting pointer stays put.
            Dimension strips = actions.getPreferredSize();
            east.setPreferredSize(new Dimension(strips.width + 4, strips.height));

            MouseAdapter hover = new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) {
                    if (dragRow != null) return; // while dragging, headers only highlight for the drop
                    hovered = true; sync(); repaint();
                }
                @Override public void mouseExited(MouseEvent e) {
                    // Crossing between our own children (and the strips appearing
                    // under a resting pointer) fires EXIT with the pointer still
                    // inside - clearing the hover would hide the strip, reflow the
                    // row and re-enter: an endless flicker where a click lands while
                    // the buttons are hidden. Only a real exit clears the hover.
                    if (FolderHeader.this.getMousePosition(true) != null) return;
                    hovered = false; sync(); repaint();
                }
                @Override public void mouseClicked(MouseEvent e) {
                    if (editing || confirming || SwingUtilities.isRightMouseButton(e)) return;
                    // A click that misses a button by a pixel must never collapse
                    // the folder: the strips' bounds live in their host's space, so
                    // convert them into header space before the contains() test.
                    Point p = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), FolderHeader.this);
                    Rectangle ar = SwingUtilities.convertRectangle(actions.getParent(), actions.getBounds(), FolderHeader.this);
                    Rectangle cr = SwingUtilities.convertRectangle(confirm.getParent(), confirm.getBounds(), FolderHeader.this);
                    if (actions.isVisible() && ar.contains(p)) return;
                    if (confirm.isVisible() && cr.contains(p)) return;
                    boolean wasOpen = closedFolders.remove(folder);
                    if (!wasOpen) closedFolders.add(folder);
                    saveFolders();
                    rebuild();
                }
            };
            addMouseListener(hover);
            mid.addMouseListener(hover);
            east.addMouseListener(hover);

            // Keyboard parity with the click: focus the header, ENTER/SPACE
            // collapses or opens the folder (the same rules the click uses to
            // spare the action strips).
            setFocusable(true);
            addKeyListener(new java.awt.event.KeyAdapter() {
                @Override public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() != KeyEvent.VK_ENTER && e.getKeyCode() != KeyEvent.VK_SPACE) return;
                    if (editing || confirming) return;
                    if (actions.isVisible() || confirm.isVisible()) return;
                    boolean wasOpen = closedFolders.remove(folder);
                    if (!wasOpen) closedFolders.add(folder);
                    saveFolders();
                    rebuild();
                    e.consume();
                }
            });
            addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusGained(java.awt.event.FocusEvent e) {
                    hovered = true; sync(); repaint();
                }
                @Override public void focusLost(java.awt.event.FocusEvent e) {
                    hovered = false; sync(); repaint();
                }
            });

            JPopupMenu pm = new JPopupMenu();
            JMenuItem ren = new JMenuItem(Lang.t("Rename folder", "Renomear pasta"));
            ren.addActionListener(e -> beginEdit());
            JMenuItem del = new JMenuItem(Lang.t("Delete folder...", "Excluir pasta..."));
            del.addActionListener(e -> { if (!confirming) { confirming = true; sync(); } });
            pm.add(ren);
            pm.add(del);
            setComponentPopupMenu(pm);
        }

        private JComponent buildTitle() {
            JLabel l = new JLabel(folder);
            l.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD));
            l.setForeground(AgentTheme.FAINT);
            return l;
        }

        private void sync() {
            boolean busy = editing || confirming;
            actions.setVisible(hovered && !busy);
            confirm.setVisible(confirming);
            revalidate();
            repaint();
        }

        private void endConfirm() {
            confirming = false;
            sync();
            replayIfDeferred();
        }

        /** Swaps the folder name for an inline editor (Enter commits, Esc cancels). */
        private void beginEdit() {
            if (editing) return;
            editing = true;
            JTextField editor = AgentTheme.field("", 0);
            editor.setText(folder);
            editor.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD));
            editor.setForeground(AgentTheme.TEXT);
            liveFolderEditor = editor;
            editor.addActionListener(e -> commitEdit());
            editor.addKeyListener(new java.awt.event.KeyAdapter() {
                @Override public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) cancelEdit();
                }
            });
            editor.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusLost(java.awt.event.FocusEvent e) { commitEdit(); }
            });
            swapTitle(editor);
            sync();
            SwingUtilities.invokeLater(() -> {
                if (editor.isDisplayable()) { editor.requestFocusInWindow(); editor.selectAll(); }
            });
        }

        private void commitEdit() {
            if (!editing) return;
            String next = titleSlot instanceof JTextField f ? sanitizeFolderName(f.getText()) : "";
            editing = false;
            liveFolderEditor = null;
            swapTitle(buildTitle());
            if (next.isEmpty() || next.equals(folder)) {
                replayIfDeferred();
                repaint();
                return;
            }
            deferredRefresh = false; // the rename's refresh re-renders the whole list
            renameFolder(folder, next);
        }

        private void cancelEdit() {
            if (!editing) return;
            editing = false;
            liveFolderEditor = null;
            swapTitle(buildTitle());
            replayIfDeferred();
            repaint();
        }

        /** Swap the title slot in place (label ↔ editor). */
        private void swapTitle(JComponent next) {
            Container host = titleSlot.getParent();
            if (host == null) return;
            int idx = host.getComponentZOrder(titleSlot);
            host.remove(idx);
            titleSlot = next;
            host.add(titleSlot, Math.max(0, idx));
            revalidate();
            repaint();
        }

        @Override protected void paintComponent(Graphics g) {
            if (folder.equals(dragOverFolder)) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(AgentTheme.TINT_ACCENT);
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1,
                        AgentTheme.RADIUS_SMALL, AgentTheme.RADIUS_SMALL));
                g2.setColor(AgentTheme.ACCENT);
                g2.draw(new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1,
                        AgentTheme.RADIUS_SMALL, AgentTheme.RADIUS_SMALL));
                g2.dispose();
            }
            super.paintComponent(g);
        }

        @Override public Dimension getPreferredSize() { return new Dimension(availWidth(), Math.max(28, super.getPreferredSize().height)); }

        @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, Math.max(28, super.getPreferredSize().height)); }
    }

    /** Small name prompt for "Nova pasta…" (like the file manager's new folder). */
    private String promptFolderName() {
        Object v = JOptionPane.showInputDialog(this,
                Lang.t("Name of the new folder:", "Nome da nova pasta:"),
                Lang.t("New folder", "Nova pasta"), JOptionPane.PLAIN_MESSAGE, null, null, "");
        return sanitizeFolderName(v == null ? "" : String.valueOf(v));
    }

    // ---- mapping helpers -------------------------------------------------------------------------

    static String statusLabel(String s) {
        return switch (s == null ? "" : s) {
            case "running" -> Lang.t("running", "executando");
            case "waiting" -> Lang.t("waiting", "aguardando");
            case "completed" -> Lang.t("completed", "concluída");
            case "error" -> Lang.t("failed", "falhou");
            default -> Lang.t("idle", "parada");
        };
    }

    static Color statusColor(String s) {
        return switch (s == null ? "" : s) {
            case "running" -> AgentTheme.ACCENT;
            case "waiting" -> AgentTheme.WARN;
            case "completed" -> AgentTheme.OK;
            case "error" -> AgentTheme.ERROR;
            default -> AgentTheme.MUTED;
        };
    }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v); }

    private static long ts(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return java.time.Instant.parse(s).toEpochMilli(); } catch (RuntimeException ignore) { }
            try {
                return java.time.LocalDateTime.parse(s)
                        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            } catch (RuntimeException ignore) { }
        }
        return 0L;
    }

    static SessionMode modeOf(Object v) {
        if (v instanceof SessionMode m) return m;
        if (v instanceof String s && !s.isBlank()) {
            try { return SessionMode.valueOf(s.trim().toUpperCase()); } catch (IllegalArgumentException ignore) { }
        }
        return SessionMode.SEGURO;
    }
}
