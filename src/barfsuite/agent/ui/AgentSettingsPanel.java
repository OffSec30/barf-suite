package barfsuite.agent.ui;

import barfsuite.ai.AiApi;
import barfsuite.ai.AiTypes;
import barfsuite.ai.ProviderPresets;
import barfsuite.agent.MemoryStore;
import barfsuite.agent.RagStore;
import barfsuite.agent.SessionMode;
import barfsuite.ui.FileChooser;
import barfsuite.ui.Lang;

import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.filechooser.FileFilter;
import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The agent settings page - providers (list + editor with test connection),
 * agent defaults, memory, RAG ingest and browser data. Persistence stays with
 * the {@link Delegate}: the panel never touches disk itself.
 */
public class AgentSettingsPanel extends JPanel {
    public static final long serialVersionUID = -4514580610983696622L;

    /**
     * Callbacks the hosting window wires to the engine/settings store. The
     * newer management callbacks (RAG sources, memory editing) have DEFAULTS
     * served by the stores registered at boot, so an existing Delegate keeps
     * compiling - hosts that want custom routing override them.
     */
    public interface Delegate {
        List<AiTypes.Provider> loadProviders();
        void saveProviders(List<AiTypes.Provider> all, String defaultId);
        String defaultProviderId();
        SessionMode defaultMode();
        void saveDefaultMode(SessionMode mode);
        int maxIterations();
        void saveMaxIterations(int max);
        List<Map<String, Object>> memories();
        boolean deleteMemory(String id);
        void ingestRag(java.nio.file.Path file);
        void clearBrowserData();

        // ---- RAG management (defaults → the store registered at boot) ----

        /** Totals: chunks, sources, bytes and the active retrieval mode. */
        default Map<String, Object> ragStats() { return RagStore.uiStats(); }
        /** One entry per ingested source: source, chunks, chars. */
        default List<Map<String, Object>> ragSources() { return RagStore.uiSources(); }
        /** Deletes every chunk of one source. */
        default boolean deleteRagSource(String source) { return RagStore.uiDeleteSource(source); }
        /** Deletes every ingested chunk; returns how many went. */
        default int clearRag() { return RagStore.uiClearAll(); }
        /** Re-seeds the bundled KB (dedupe makes it idempotent); returns new chunks. */
        default int reingestRag() { return RagStore.uiReingest(); }

        // ---- memory editing (defaults → the store registered at boot) ----

        /** Rewrites the text of one memory. */
        default boolean updateMemory(String id, String content) { return MemoryStore.uiUpdate(id, content); }
        /** Deletes every memory; returns how many went. */
        default int clearMemories() { return MemoryStore.uiClearAll(); }
    }

    private static final String MASK = ProviderPresets.API_KEY_MASK;
    private static final SessionMode[] MODES = { SessionMode.SEGURO, SessionMode.OPERACIONAL, SessionMode.TOTAL };
    private static final String[] MODE_LABELS = { Lang.t("Safe", "Seguro"), Lang.t("Operational", "Operacional"),
            Lang.t("Full Access - #Pwn3dAll", "Acesso Total - #OwnaEles") };

    private final Delegate delegate;

    private List<AiTypes.Provider> working = new ArrayList<>();
    private String defaultId;
    private String selectedId;

    private JComponent listHost;
    private JPanel listColumn;
    private JPanel editorHost;
    private CardLayout editorCards;
    private JTextField nameField;
    private JCheckBox enableSwitch;
    private JTextField baseUrlField;
    private JPasswordField tokenField;
    private JTextField modelField;
    /** The connection-test verdict: a coloured pill and the full server message. */
    private JLabel statusBadge;
    private JTextArea testResult;
    private JScrollPane testScroll;
    private JButton testBtn;
    private JLabel note;
    private final Timer noteTimer = new Timer(3500, e -> showNote("", false));
    private JLabel providerCount;
    private AgentTheme.AgentCombo modeCombo;
    private JTextField iterField;
    private int lastValidIterations = 30;
    /** Memory pane: kept so edits/deletes can rebuild the whole list. */
    private JScrollPane memoryScroll;
    /** RAG pane: stats line, source list and its scroll - refreshed after every action. */
    private JLabel ragStatsLine;
    private JPanel ragList;
    private JScrollPane ragScroll;

    public AgentSettingsPanel(Delegate delegate) {
        this.delegate = delegate;
        loadWorking();
        buildUi();
        selectProvider(selectedId);
    }

    // ── static dialogs (dark, shared with the tool window) ────────────────────

    /** A dark message dialog - replaces the light JOptionPane. */
    public static void message(Component parent, String title, String body, boolean error) {
        Window owner = windowOf(parent);
        JDialog d = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 0));
        root.setBackground(AgentTheme.BG);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        JLabel icon = new JLabel(error ? AgentIcons.alert(24, AgentTheme.ERROR) : AgentIcons.check(24, AgentTheme.OK));
        icon.setVerticalAlignment(SwingConstants.TOP);
        top.add(icon, BorderLayout.WEST);
        JLabel text = AgentTheme.html("<div style='width:340px'>" + AgentTheme.esc(body) + "</div>");
        text.setForeground(AgentTheme.TEXT);
        top.add(text, BorderLayout.CENTER);
        root.add(top, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        btns.setOpaque(false);
        JButton ok = AgentTheme.button(Lang.t("close", "fechar"), null, AgentTheme.BtnStyle.GHOST);
        ok.addActionListener(e -> d.dispose());
        btns.add(ok);
        south.add(btns, BorderLayout.EAST);
        root.add(south, BorderLayout.SOUTH);

        d.setContentPane(root);
        d.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.set.msg.esc");
        d.getRootPane().getActionMap().put("agent.set.msg.esc", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { d.dispose(); }
        });
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    /** A dark two-button confirm. */
    public static boolean confirm(Component parent, String title, String body) {
        Window owner = windowOf(parent);
        JDialog d = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        final boolean[] yes = { false };

        JPanel root = new JPanel(new BorderLayout(0, 0));
        root.setBackground(AgentTheme.BG);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        JLabel icon = new JLabel(AgentIcons.alert(24, AgentTheme.WARN));
        icon.setVerticalAlignment(SwingConstants.TOP);
        top.add(icon, BorderLayout.WEST);
        JLabel text = AgentTheme.html("<div style='width:340px'>" + AgentTheme.esc(body) + "</div>");
        text.setForeground(AgentTheme.TEXT);
        top.add(text, BorderLayout.CENTER);
        root.add(top, BorderLayout.CENTER);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false);
        JButton cancel = AgentTheme.button(Lang.t("cancel", "cancelar"), null, AgentTheme.BtnStyle.GHOST);
        cancel.addActionListener(e -> d.dispose());
        JButton ok = AgentTheme.button(Lang.t("confirm", "confirmar"), null, AgentTheme.BtnStyle.DANGER);
        ok.addActionListener(e -> { yes[0] = true; d.dispose(); });
        btns.add(cancel);
        btns.add(ok);
        root.add(btns, BorderLayout.SOUTH);

        d.setContentPane(root);
        d.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.set.cf.esc");
        d.getRootPane().getActionMap().put("agent.set.cf.esc", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { d.dispose(); }
        });
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
        return yes[0];
    }

    // ── ui ────────────────────────────────────────────────────────────────────

    private void buildUi() {
        setLayout(new BorderLayout(0, 0));
        setBackground(AgentTheme.BG);
        setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        // Header.
        JPanel header = new JPanel(new BorderLayout(0, 8));
        header.setOpaque(false);
        Box titleRow = Box.createHorizontalBox();
        JLabel title = AgentTheme.heading(Lang.t("Agent settings", "Configurações do agente"));
        titleRow.add(title);
        titleRow.add(Box.createHorizontalGlue());
        header.add(titleRow, BorderLayout.NORTH);
        // The subline gets a row of its own: the root warning is long, and
        // sharing the line with the title clips it right where it matters.
        JLabel sub;
        if (runningAsRoot()) {
            sub = AgentTheme.muted(Lang.t(
                    "running as root: settings live in /root and the user's clipboard may not reach this app - launch the suite from your own account",
                    "rodando como root: configurações ficam em /root e a clipboard do usuário pode não chegar a este app - abra o suite pela sua conta"));
            sub.setForeground(AgentTheme.WARN);
        } else {
            sub = AgentTheme.muted(Lang.t("keys are saved in the suite's settings file",
                    "chaves ficam salvas no arquivo de configurações do suite"));
        }
        header.add(sub, BorderLayout.CENTER);
        header.add(AgentTheme.hairline(), BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        Page page = new Page();
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        page.setBackground(AgentTheme.BG);
        page.add(providersCard());
        page.add(Box.createVerticalStrut(12));
        page.add(sectionsGrid());
        page.add(Box.createVerticalGlue());

        JScrollPane body = AgentTheme.scroll(page, AgentTheme.BG);
        body.setBorder(null);
        add(body, BorderLayout.CENTER);
    }

    /** Width-tracking scrollable page (reflows with the viewport). */
    private static final class Page extends JPanel implements Scrollable {
        public static final long serialVersionUID = 4215465421289152920L;
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return 96; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    // ── providers card ────────────────────────────────────────────────────────

    private JComponent providersCard() {
        JPanel card = new AgentTheme.Card(AgentTheme.CARD, AgentTheme.BORDER) {
            @Override public Dimension getMaximumSize() {
                // Live, not frozen at build time: the note and the fields can
                // grow with language or font, and a frozen cap clips them.
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createEmptyBorder(14, 14, 12, 14));
        card.setAlignmentX(LEFT_ALIGNMENT);

        Box head = Box.createHorizontalBox();
        JLabel cap = AgentTheme.bold(Lang.t("Providers", "Provedores"));
        head.add(cap);
        head.add(Box.createHorizontalStrut(8));
        providerCount = AgentTheme.monoSmall("");
        providerCount.setForeground(AgentTheme.FAINT);
        head.add(providerCount);
        head.add(Box.createHorizontalGlue());
        JButton addPreset = AgentTheme.button("+ preset", AgentIcons.plus(12, AgentTheme.ACCENT), AgentTheme.BtnStyle.GHOST);
        addPreset.setToolTipText(Lang.t("Add a provider from the presets", "Adicionar um provedor dos presets"));
        addPreset.addActionListener(e -> showPresetPopup(addPreset));
        head.add(addPreset);
        card.add(head);
        card.add(Box.createVerticalStrut(10));

        // List column + editor side by side.
        listColumn = new JPanel();
        listColumn.setLayout(new BoxLayout(listColumn, BoxLayout.Y_AXIS));
        listColumn.setOpaque(false);
        JScrollPane listScroll = AgentTheme.scroll(listColumn, AgentTheme.PANEL);
        listScroll.setBorder(BorderFactory.createLineBorder(AgentTheme.BORDER_SOFT));
        listScroll.setPreferredSize(new Dimension(292, 248));
        listScroll.getViewport().setBorder(null);

        editorHost = new JPanel();
        editorCards = new CardLayout();
        editorHost.setLayout(editorCards);
        editorHost.setOpaque(false);
        editorHost.add(wrapNorth(buildEditor()), "form");
        editorHost.add(AgentTheme.emptyState(AgentIcons.gear(26, AgentTheme.FAINT),
                Lang.t("No provider selected", "Nenhum provedor selecionado"),
                Lang.t("Pick one from the list on the left.", "Escolha um da lista à esquerda.")), "empty");

        JPanel row = new JPanel(new BorderLayout(12, 0)) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, Math.max(260, getPreferredSize().height));
            }
        };
        row.setOpaque(false);
        row.add(listScroll, BorderLayout.WEST);
        row.add(editorHost, BorderLayout.CENTER);
        card.add(row);
        card.add(Box.createVerticalStrut(8));

        Box foot = Box.createHorizontalBox();
        note = AgentTheme.muted("");
        note.setForeground(AgentTheme.MUTED);
        foot.add(note);
        foot.add(Box.createHorizontalGlue());
        JButton save = AgentTheme.button(Lang.t("Save providers", "Salvar provedores"),
                AgentIcons.check(12, AgentTheme.ON_ACCENT), AgentTheme.BtnStyle.PRIMARY);
        save.addActionListener(e -> saveAll());
        foot.add(save);
        card.add(foot);

        refreshCount();
        return card;
    }

    private JComponent buildEditor() {
        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setOpaque(false);

        nameField = AgentTheme.field(Lang.t("provider name", "nome do provedor"));
        baseUrlField = AgentTheme.monoField(Lang.t("https://api.example.com/v1", "https://api.exemplo.com/v1"), 0);
        modelField = AgentTheme.monoField(Lang.t("model", "modelo"), 0);
        tokenField = new JPasswordField();
        tokenField.setFont(AgentTheme.MONO);
        tokenField.setForeground(AgentTheme.TEXT);
        tokenField.setBackground(AgentTheme.RAISED);
        tokenField.setCaretColor(AgentTheme.ACCENT);
        tokenField.setBorder(AgentTheme.fieldBorder());
        tokenField.setEchoChar('•');
        // Ctrl+V com clipboard sem texto (a chave foi copiada dentro de uma VM
        // cujo clipboard não cruza para o host, ou uma imagem foi copiada) não
        // faz nada e lê como campo quebrado — o binding responde com o motivo.
        // Com texto, delega ao paste real dos campos de texto (editor kit).
        tokenField.getInputMap(javax.swing.JComponent.WHEN_FOCUSED)
                .put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_V,
                        java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "agent.token.paste");
        tokenField.getActionMap().put("agent.token.paste", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                try {
                    java.awt.datatransfer.Transferable t = java.awt.Toolkit.getDefaultToolkit()
                            .getSystemClipboard().getContents(tokenField);
                    if (t == null || !t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor)) {
                        // The clipboard carries no text for this app (a key
                        // copied inside a virtual machine, or by some Wayland
                        // apps, does not cross over); the X11 primary selection
                        // - whatever the mouse most recently selected - is the
                        // second place a key may be.
                        try {
                            java.awt.datatransfer.Transferable sel = java.awt.Toolkit.getDefaultToolkit()
                                    .getSystemSelection() == null ? null
                                    : java.awt.Toolkit.getDefaultToolkit().getSystemSelection().getContents(tokenField);
                            if (sel != null && sel.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor)) {
                                t = sel;
                            }
                        } catch (Exception ignore) { /* no primary selection: report below */ }
                    }
                    if (t == null || !t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor)) {
                        setTestIdle(Lang.t("Nothing to paste: the system clipboard has no text for this app (a key copied inside a virtual machine, or by some Wayland apps, does not cross over). Type it, or use 'from file…' / 'ai.key' to load it from a file.",
                                           "Nada para colar: a área de transferência não tem texto para este app (chave copiada dentro de máquina virtual, ou por alguns apps Wayland, não cruza). Digite manualmente, ou use 'de arquivo…' / 'ai.key' para carregar de um arquivo."));
                        return;
                    }
                } catch (Exception ignore) {
                    // clipboard ilegível: segue para o paste padrão
                }
                // Campos de texto colam pelo editor kit, não pelo TransferHandler.
                Action paste = tokenField.getActionMap().get(javax.swing.text.DefaultEditorKit.pasteAction);
                if (paste == null) for (Action a : new javax.swing.text.DefaultEditorKit().getActions())
                    if (javax.swing.text.DefaultEditorKit.pasteAction.equals(a.getValue(Action.NAME))) { paste = a; break; }
                if (paste != null) paste.actionPerformed(new java.awt.event.ActionEvent(tokenField,
                        java.awt.event.ActionEvent.ACTION_PERFORMED, (String) paste.getValue(Action.NAME)));
            }
        });

        javax.swing.event.DocumentListener dl = new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { applyEditorGuarded(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { applyEditorGuarded(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { applyEditorGuarded(); }
        };
        nameField.getDocument().addDocumentListener(dl);
        baseUrlField.getDocument().addDocumentListener(dl);
        modelField.getDocument().addDocumentListener(dl);
        tokenField.getDocument().addDocumentListener(dl);

        enableSwitch = AgentTheme.switchBox(Lang.t("provider enabled", "provedor ativo"), true);
        enableSwitch.addActionListener(e -> applyEditorGuarded());

        form.add(labeled(Lang.t("name", "nome"), nameField));
        form.add(Box.createVerticalStrut(8));
        form.add(labeled(Lang.t("base url", "url base"), baseUrlField));
        form.add(Box.createVerticalStrut(8));
        // The key often cannot cross to this app through the system clipboard
        // (it was copied inside a virtual machine, or by a Wayland app whose
        // clipboard this X11 client does not see), so the field carries its own
        // file loaders: save the key as one line of text - either as
        // ~/.barfsuite/ai.key for the one-click button, or anywhere on disk for
        // 'from file…' - and load it here.
        Box tokenRow = Box.createHorizontalBox();
        tokenRow.add(tokenField);
        tokenRow.add(Box.createHorizontalStrut(6));
        java.nio.file.Path aiKey = java.nio.file.Path.of(
                System.getProperty("user.home"), ".barfsuite", "ai.key");
        if (java.nio.file.Files.isRegularFile(aiKey)) {
            try {
                int n = readKeyLine(aiKey).length();
                if (n > 0) {
                    JButton aiKeyBtn = AgentTheme.button(Lang.t("ai.key (" + n + ")", "ai.key (" + n + ")"),
                            AgentIcons.check(12, AgentTheme.OK), AgentTheme.BtnStyle.GHOST);
                    aiKeyBtn.setToolTipText(aiKey.toString());
                    aiKeyBtn.addActionListener(e -> {
                        String k = null;
                        try { k = readKeyLine(aiKey); } catch (Exception ignore) { /* keep null */ }
                        applyKeyText(k, Lang.t("Key loaded from " + aiKey + " - Save providers to persist it.",
                                "Chave carregada de " + aiKey + " - Salve provedores para gravá-la."));
                    });
                    tokenRow.add(aiKeyBtn);
                    tokenRow.add(Box.createHorizontalStrut(6));
                }
            } catch (Exception ignore) { /* unreadable file: the button just does not appear */ }
        }
        JButton keyFileBtn = AgentTheme.button(Lang.t("from file…", "de arquivo…"),
                AgentIcons.flow(12, AgentTheme.ACCENT), AgentTheme.BtnStyle.GHOST);
        keyFileBtn.setToolTipText(Lang.t("Load the API key from a text file (one line)",
                "Carrega a chave de API de um arquivo de texto (uma linha)"));
        keyFileBtn.addActionListener(e -> loadKeyFromFile());
        tokenRow.add(keyFileBtn);
        tokenRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, tokenField.getPreferredSize().height));
        form.add(labeled(Lang.t("token (hidden; leave empty to keep the saved key)", "token (oculto; deixe vazio para manter a chave salva)"), tokenRow));
        form.add(Box.createVerticalStrut(8));

        // model field with a picker: the provider's live catalogue beats typing
        // ids from memory (catalogues change; a dead id answers 400 on every call).
        Box modelRow = Box.createHorizontalBox();
        modelRow.add(modelField);
        JButton modelsBtn = AgentTheme.button(Lang.t("models", "modelos"),
                AgentIcons.flow(12, AgentTheme.ACCENT), AgentTheme.BtnStyle.GHOST);
        modelsBtn.addActionListener(e -> listModels(modelsBtn));
        modelRow.add(Box.createHorizontalStrut(6));
        modelRow.add(modelsBtn);
        modelRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, modelField.getPreferredSize().height));
        form.add(labeled(Lang.t("model", "modelo"), modelRow));
        form.add(Box.createVerticalStrut(10));

        Box flags = Box.createHorizontalBox();
        flags.add(enableSwitch);
        flags.add(Box.createHorizontalGlue());
        form.add(flags);
        form.add(Box.createVerticalStrut(10));

        Box actions = Box.createHorizontalBox();
        statusBadge = AgentTheme.monoSmall(" ");
        statusBadge.setOpaque(true);
        statusBadge.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        statusBadge.setForeground(AgentTheme.MUTED);
        JButton test = AgentTheme.button(Lang.t("Test connection", "Testar conexão"), AgentIcons.bolt(12, AgentTheme.ACCENT), AgentTheme.BtnStyle.GHOST);
        testBtn = test;
        test.addActionListener(e -> testConnection(test));
        JButton remove = AgentTheme.button(Lang.t("remove", "remover"), AgentIcons.trash(12, AgentTheme.ERROR), AgentTheme.BtnStyle.DANGER);
        remove.addActionListener(e -> removeSelected());
        actions.add(test);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(remove);
        actions.add(Box.createHorizontalStrut(10));
        actions.add(statusBadge);
        actions.add(Box.createHorizontalGlue());
        form.add(actions);
        form.add(Box.createVerticalStrut(6));

        // The full server verdict - a fixed-height wrapped area that is ALWAYS
        // in the layout: toggling visibility inside a height-frozen card was
        // clipping the message. Empty when idle, scrolls when long.
        testResult = new JTextArea();
        testResult.setLineWrap(true);
        testResult.setWrapStyleWord(true);
        testResult.setEditable(false);
        testResult.setFocusable(false);
        testResult.setFont(AgentTheme.MONO);
        testResult.setOpaque(false);
        testResult.setForeground(AgentTheme.MUTED);
        testResult.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
        int lh = testResult.getFontMetrics(testResult.getFont()).getHeight();
        testScroll = AgentTheme.scroll(testResult, AgentTheme.PANEL);   // the FIELD - a local was leaving it null (NPE on the verdict)
        testScroll.setBorder(null);
        testScroll.setPreferredSize(new Dimension(360, lh * 5 + 8));
        testScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, lh * 5 + 8));
        form.add(testScroll);

        return form;
    }

    /** Pill + detail: a short coloured verdict and the full server message below it.
     * Purely textual changes - the layout never resizes. */
    private void setTestStatus(boolean ok, Integer status, String text) {
        if (ok) {
            statusBadge.setText("ok");
            statusBadge.setForeground(AgentTheme.OK);
            statusBadge.setBackground(alpha(AgentTheme.OK, 34));
            testResult.setForeground(AgentTheme.OK);
        } else {
            statusBadge.setText(status != null
                    ? Lang.t("failed - HTTP ", "falhou - HTTP ") + status
                    : Lang.t("failed", "falhou"));
            statusBadge.setForeground(AgentTheme.ERROR);
            statusBadge.setBackground(alpha(AgentTheme.ERROR, 30));
            testResult.setForeground(AgentTheme.ERROR);
        }
        testResult.setText(text == null ? "" : text);
        testScroll.getVerticalScrollBar().setValue(0);
    }

    /** Neutral state: no pill colour, muted text (or nothing). */
    private void setTestIdle(String text) {
        statusBadge.setText(" ");
        statusBadge.setBackground(null);
        statusBadge.setForeground(AgentTheme.MUTED);
        testResult.setForeground(AgentTheme.MUTED);
        testResult.setText(text == null ? "" : text);
    }

    /** A network verdict belongs to the provider it probed: drop it once the editor shows another one. */
    private boolean staleTest(String testedId) {
        AiTypes.Provider cur = selected();
        return cur == null || !cur.id().equals(testedId);
    }

    /** The same colour with an alpha, for the pill's soft fill. */
    private static Color alpha(Color c, int a) {
        return barfsuite.ui.Theme.alpha(c, a);
    }

    /** Keeps a BoxLayout-Y form pinned to the top of its card. */
    private static JComponent wrapNorth(JComponent c) {
        JPanel w = new JPanel(new BorderLayout());
        w.setOpaque(false);
        w.add(c, BorderLayout.NORTH);
        return w;
    }

    private JComponent labeled(String cap, JComponent field) {
        Box col = Box.createVerticalBox();
        JLabel l = AgentTheme.monoSmall(cap);
        l.setForeground(AgentTheme.FAINT);
        col.add(l);
        col.add(Box.createVerticalStrut(3));
        col.add(field);
        col.setMaximumSize(new Dimension(Integer.MAX_VALUE, col.getPreferredSize().height));
        return col;
    }

    private void applyEditor() {
        AiTypes.Provider p = selected();
        if (p == null) return;
        char[] pw = tokenField.getPassword();
        String typed = new String(pw);
        java.util.Arrays.fill(pw, '\0'); // don't leave the key copies on the heap
        String key = (typed.isEmpty() || MASK.equals(typed)) ? p.apiKey() : typed;
        AiTypes.Provider np = new AiTypes.Provider(p.id(), nameField.getText().trim(),
                p.kind(), baseUrlField.getText().trim(), key, modelField.getText().trim(),
                enableSwitch.isSelected());
        int i = indexOf(np.id());
        if (i >= 0) working.set(i, np);
        rebuildRows();
        refreshCount();
    }

    private void fillEditor(AiTypes.Provider p) {
        boolean guard = editorGuard(true);
        try {
            nameField.setText(p.label() == null ? "" : p.label());
            baseUrlField.setText(p.baseUrl() == null ? "" : p.baseUrl());
            modelField.setText(p.model() == null ? "" : p.model());
            tokenField.setText(""); // empty means keep the saved key; the mask would trap typing and pasting
            enableSwitch.setSelected(p.enabled());
            // A test still running for the previous provider belongs to it: a
            // late verdict must not re-enable the button or write here.
            testBtn.setEnabled(true);
            setTestIdle("");
        } finally {
            editorGuard(guard);
        }
    }

    /** Stops editor DocumentListeners from writing back while the editor is being filled. */
    private boolean guard;
    private boolean editorGuard(boolean on) { boolean old = guard; guard = on; return old; }

    /** The token field is the reason an operator opens this dialog: put the keyboard there. */
    public void focusTokenField() {
        tokenField.requestFocusInWindow();
        tokenField.setCaretPosition(0);
    }

    /**
     * Loads the API key from a text file into the token field - the clipboard
     * does not always cross from virtual machines or Wayland apps to this
     * X11 client, and a file always does. The key is the first non-empty line,
     * trimmed of whitespace and a byte-order mark. Opens the suite's own
     * picker (clickable path steps, places, filter box) rather than the
     * toolkit's chooser.
     */
    private void loadKeyFromFile() {
        FileChooser ch = new FileChooser();
        ch.setDialogTitle(Lang.t("Load API key from file", "Carregar chave de API de arquivo"));
        if (ch.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.io.File f = ch.getSelectedFile();
        if (f == null) return;
        String key = null;
        try {
            key = readKeyLine(f.toPath());
        } catch (Exception ex) {
            showNote(Lang.t("Could not read the file: ", "Não consegui ler o arquivo: ")
                    + clip(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(), 80), true);
            return;
        }
        if (key == null) {
            showNote(Lang.t("The file has no text: the key is the first non-empty line.",
                    "O arquivo não tem texto: a chave é a primeira linha não vazia."), true);
            return;
        }
        if (key.length() > 4096) {
            showNote(Lang.t("That line is too long to be an API key (over 4096 chars).",
                    "Essa linha é grande demais para uma chave de API (mais de 4096 caracteres)."), true);
            return;
        }
        applyKeyText(key, Lang.t("Key loaded from the file (", "Chave carregada do arquivo (")
                + key.length() + Lang.t(" chars) - Save providers to persist it.",
                        " caracteres) - Salve provedores para gravá-la."));
    }

    /** First non-empty line of a text file, without whitespace and a BOM. Read line by line, so a huge file costs little. */
    private static String readKeyLine(java.nio.file.Path p) throws java.io.IOException {
        try (java.io.BufferedReader r = java.nio.file.Files.newBufferedReader(p, java.nio.charset.StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                String s = line.strip();
                if (s.startsWith("\uFEFF")) s = s.substring(1).strip();
                if (!s.isEmpty()) return s;
            }
        }
        return null;
    }

    /** Puts a key into the token field and refreshes the editor as a user edit. */
    private void applyKeyText(String key, String note) {
        if (key == null || key.isEmpty()) {
            showNote(Lang.t("Could not read the key file.", "Não consegui ler o arquivo da chave."), true);
            return;
        }
        if (key.length() > 4096) {
            showNote(Lang.t("That line is too long to be an API key (over 4096 chars).",
                    "Essa linha é grande demais para uma chave de API (mais de 4096 caracteres)."), true);
            return;
        }
        boolean guard = editorGuard(true);
        try {
            tokenField.setText(key);
            tokenField.setCaretPosition(0);
        } finally {
            editorGuard(guard);
        }
        applyEditorGuarded();
        showNote(note, false);
    }

    /** Whether the suite runs with root's home - sudo launches land here. */
    private static boolean runningAsRoot() {
        return barfsuite.core.Launch.runningAsRoot();
    }

    private void applyEditorGuarded() { if (!guard) applyEditor(); }

    private void testConnection(JButton test) {
        AiTypes.Provider p = selected();
        if (p == null) return;
        char[] pw = tokenField.getPassword();
        String typed = new String(pw);
        java.util.Arrays.fill(pw, '\0'); // don't leave the key copies on the heap
        AiTypes.Provider probe = new AiTypes.Provider(p.id(), p.label(), p.kind(), p.baseUrl(),
                (typed.isEmpty() || MASK.equals(typed)) ? p.apiKey() : typed, p.model(), p.enabled());
        if (probe.apiKey() == null || probe.apiKey().isEmpty()) {
            setTestStatus(false, null, Lang.t("no token to test", "sem token para testar"));
            return;
        }
        test.setEnabled(false);
        setTestIdle(Lang.t("testing...", "testando..."));
        // The verdict is only current while this provider is still the one on
        // screen: drop a late callback when the editor shows someone else.
        String testedId = p.id();
        Thread t = new Thread(() -> {
            String reply;
            try {
                reply = AiApi.ping(probe);
            } catch (RuntimeException first) {
                String base = first.getMessage();
                Integer st = first instanceof AiTypes.AiError ? ((AiTypes.AiError) first).status : null;
                SwingUtilities.invokeLater(() -> {
                    if (staleTest(testedId)) return;
                    test.setEnabled(true);
                    // the message already carries the server's own text (AiClient
                    // statusError) - show it whole; the area wraps.
                    setTestStatus(false, st,
                            base == null || base.isBlank() ? first.getClass().getSimpleName() : base);
                });
                // On a 4xx the failure is about WHAT was sent - diagnose it here,
                // live: the account catalogue, then body and transport variants.
                if (st != null && st >= 400 && st < 500 && st != 401 && st != 403) {
                    StringBuilder d = new StringBuilder(
                            base == null || base.isBlank() ? first.getClass().getSimpleName() : base);
                    List<String> ids = null;
                    try {
                        ids = AiApi.models(probe);
                    } catch (RuntimeException me) {
                        d.append('\n').append(Lang.t("model catalogue: ", "catálogo de models: "))
                                .append(me.getMessage());
                    }
                    if (ids != null) {
                        String cur = probe.model();
                        boolean listed = cur != null && ids.contains(cur);
                        d.append('\n').append(Lang.t("account catalogue has ", "o catálogo da conta tem "))
                                .append(ids.size()).append(Lang.t(" models; '", " models; '")).append(cur)
                                .append(listed
                                        ? Lang.t("' IS listed - the server rejects the request itself.",
                                                "' ESTÁ listado - o servidor rejeita a própria requisição.")
                                        : Lang.t("' is NOT listed - pick one with the models button.",
                                                "' NÃO está listado - escolha um com o botão modelos."));
                    }
                    // The probe sends temperature 0 / max_tokens 16 - extremes some
                    // providers reject; and some CDNs reject Java's HTTP/2 POSTs.
                    String verdict = null;
                    String[][] variants = {
                            {"0.5", "16", "false", Lang.t(
                                    "temperature 0 is rejected - with 0.5 it answers ok (real chat uses 0.4; it will work).",
                                    "temperature 0 é rejeitada - com 0.5 responde ok (o chat real usa 0.4; funcionará).")},
                            {"0", "64", "false", Lang.t(
                                    "max_tokens 16 is rejected - with 64 it answers ok.",
                                    "max_tokens 16 é rejeitado - com 64 responde ok.")},
                            {"0.5", "64", "false", Lang.t(
                                    "the probe extremes (temperature 0 / max_tokens 16) are rejected.",
                                    "os extremos do probe (temperature 0 / max_tokens 16) são rejeitados.")},
                            {"0", "16", "true", Lang.t(
                                    "the server rejects Java's HTTP/2 POSTs - over HTTP/1.1 it answers ok.",
                                    "o servidor rejeita POSTs HTTP/2 do Java - com HTTP/1.1 responde ok.")}};
                    for (String[] v : variants) {
                        try {
                            AiApi.probe(probe, Double.parseDouble(v[0]), Integer.parseInt(v[1]),
                                    Boolean.parseBoolean(v[2]));
                            verdict = v[3];
                            break;
                        } catch (RuntimeException ignore) { /* next variant */ }
                    }
                    if (verdict != null) d.append('\n').append(verdict);
                    else d.append('\n').append(Lang.t(
                            "every variant failed (temperature, tokens, HTTP/1.1) - check the account plan; the full bodies are in the suite log.",
                            "todas as variantes falharam (temperature, tokens, HTTP/1.1) - verifique o plano da conta; os corpos completos estão no log da suite."));
                    String full = d.toString();
                    SwingUtilities.invokeLater(() -> { if (!staleTest(testedId)) setTestStatus(false, st, full); });
                }
                return;
            }
            String ok = reply == null || reply.isBlank() ? "ok" : reply.trim();
            SwingUtilities.invokeLater(() -> {
                if (staleTest(testedId)) return;
                test.setEnabled(true);
                // An ok reply still misleads when the provider is switched off:
                // the agent will never use it, so say so in the same breath.
                String disabled = enableSwitch.isSelected() ? "" : " "
                        + Lang.t("- but the provider is disabled: switch it on and save",
                                "- mas o provedor está desabilitado: ligue-o e salve");
                setTestStatus(true, null, Lang.t("ok - replied: ", "ok - respondeu: ") + clip(ok, 60) + disabled);
            });
        }, "agent.ping");
        t.setDaemon(true);
        t.start();
    }

    /** Pulls the provider's live model catalogue and offers it in a pick popup. */
    private void listModels(JButton b) {
        AiTypes.Provider p = selected();
        if (p == null) return;
        char[] pw = tokenField.getPassword();
        String typed = new String(pw);
        java.util.Arrays.fill(pw, '\0'); // don't leave the key copies on the heap
        AiTypes.Provider probe = new AiTypes.Provider(p.id(), p.label(), p.kind(), p.baseUrl(),
                (typed.isEmpty() || MASK.equals(typed)) ? p.apiKey() : typed, p.model(), p.enabled());
        if (probe.apiKey() == null || probe.apiKey().isEmpty()) {
            showNote(Lang.t("No token to list models.", "Sem token para listar modelos."), true);
            return;
        }
        b.setEnabled(false);
        setTestIdle(Lang.t("listing models...", "listando modelos..."));
        String testedId = p.id();
        Thread t = new Thread(() -> {
            List<String> ids;
            try {
                ids = AiApi.models(probe);
            } catch (RuntimeException ex) {
                String m = ex.getMessage();
                Integer st = ex instanceof AiTypes.AiError ? ((AiTypes.AiError) ex).status : null;
                SwingUtilities.invokeLater(() -> {
                    b.setEnabled(true);
                    if (staleTest(testedId)) return;
                    setTestStatus(false, st,
                            m == null || m.isBlank() ? ex.getClass().getSimpleName() : m);
                });
                return;
            }
            SwingUtilities.invokeLater(() -> {
                b.setEnabled(true);
                if (staleTest(testedId)) return;
                setTestIdle("");
                showModelsPopup(b, ids);
            });
        }, "agent.models");
        t.setDaemon(true);
        t.start();
    }

    /** Scrollable id list under the button; picking one fills the model field. */
    private void showModelsPopup(JButton anchor, List<String> ids) {
        JPopupMenu pop = new JPopupMenu();
        pop.setBackground(AgentTheme.CARD); // the popup paints its own body too
        pop.setBorder(AgentTheme.popFrame());
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(AgentTheme.CARD);
        body.setOpaque(true);
        // Cap the list at 240 rows so a provider with thousands of models
        // can't build an unbounded popup (the note below stays honest).
        int shown = Math.min(ids.size(), 240);
        for (int i = 0; i < shown; i++) {
            String id = ids.get(i);
            JLabel l = AgentTheme.monoSmall(id);
            l.setOpaque(true);
            l.setBackground(AgentTheme.CARD);
            l.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
            body.add(l);
            l.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { l.setBackground(AgentTheme.RAISED); }
                @Override public void mouseExited(MouseEvent e) { l.setBackground(AgentTheme.CARD); }
                @Override public void mouseClicked(MouseEvent e) {
                    pop.setVisible(false);
                    modelField.setText(id);
                    applyEditor();
                }
            });
        }
        JComponent content = body;
        if (shown > 8) {
            JScrollPane sc = AgentTheme.scroll(body, AgentTheme.PANEL);
            sc.setBorder(null);
            int rowH = body.getPreferredSize().height / Math.max(1, shown);
            sc.setPreferredSize(new Dimension(360, Math.min(shown, 8) * rowH + 6));
            content = sc;
        }
        pop.add(content);
        // Below the anchor by default; above when that would leave the screen
        // bottom and above fits - staying below when neither side fits.
        int h = pop.getPreferredSize().height;
        int dy = anchor.getHeight() + 4;
        if (anchor.isShowing()) {
            Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            Point s = new Point(0, dy + h);
            SwingUtilities.convertPointToScreen(s, anchor);
            if (s.y > screen.y + screen.height) {
                Point a = new Point(0, -h - 4);
                SwingUtilities.convertPointToScreen(a, anchor);
                if (a.y >= screen.y) dy = -h - 4;
            }
        }
        pop.show(anchor, 0, dy);
        if (ids.size() > 240) showNote(ids.size() + Lang.t(" models - showing the first 240.", " modelos - primeiros 240 na lista."), false);
    }

    private void removeSelected() {
        AiTypes.Provider p = selected();
        if (p == null) return;
        working.removeIf(x -> x.id().equals(p.id()));
        selectedId = null;
        selectProvider(null);
        rebuildRows();
        refreshCount();
        showNote(Lang.t("Provider removed - save to confirm.", "Provedor removido - salve para confirmar."), false);
    }

    private void showPresetPopup(JComponent anchor) {
        JPopupMenu pop = new JPopupMenu();
        pop.setBackground(AgentTheme.CARD); // the popup paints its own body too
        pop.setBorder(AgentTheme.popFrame());
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(AgentTheme.CARD);
        body.setOpaque(true);
        int added = 0;
        for (AiTypes.Provider preset : ProviderPresets.all()) {
            if (indexOf(preset.id()) >= 0) continue;
            body.add(presetRow(pop, preset));
            added++;
        }
        if (added == 0) {
            showNote(Lang.t("All presets are already in the list.", "Todos os presets já estão na lista."), false);
            return;
        }
        // Cap the popup at six rows; longer preset lists scroll inside the body.
        JComponent content = body;
        if (added > 6) {
            Dimension bd = body.getPreferredSize();
            JScrollPane list = new JScrollPane(body,
                    ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            list.setBorder(null);
            list.getViewport().setBackground(AgentTheme.CARD);
            list.getVerticalScrollBar().setUI(new AgentTheme.DarkScrollBar());
            list.setPreferredSize(new Dimension(bd.width + 12, bd.height / added * 6));
            content = list;
        }
        pop.add(content);
        pop.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) { resetPresetRows(body); }
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(PopupMenuEvent e) { resetPresetRows(body); }
        });
        // Below the anchor by default; above when that would leave the screen
        // bottom and above fits - staying below when neither side fits.
        int h = pop.getPreferredSize().height;
        int dy = anchor.getHeight() + 4;
        if (anchor.isShowing()) {
            Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            Point s = new Point(0, dy + h);
            SwingUtilities.convertPointToScreen(s, anchor);
            if (s.y > screen.y + screen.height) {
                Point a = new Point(0, -h - 4);
                SwingUtilities.convertPointToScreen(a, anchor);
                if (a.y >= screen.y) dy = -h - 4;
            }
        }
        pop.show(anchor, 0, dy);
    }

    /** Hovered preset rows keep their RAISED fill after a close - put the base colour back. */
    private void resetPresetRows(JPanel body) {
        for (Component c : body.getComponents()) {
            if (c instanceof JComponent jc && jc.getClientProperty("agent.rowBg") instanceof Color base) {
                jc.setBackground(base);
                jc.repaint();
            }
        }
    }

    private JComponent presetRow(JPopupMenu pop, AiTypes.Provider preset) {
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setBackground(AgentTheme.CARD);
        row.setOpaque(true);
        row.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 10));
        row.putClientProperty("agent.rowBg", AgentTheme.CARD);
        JLabel l = AgentTheme.label(preset.label());
        row.add(l, BorderLayout.CENTER);
        JLabel k = AgentTheme.monoSmall(preset.id());
        k.setForeground(AgentTheme.FAINT);
        row.add(k, BorderLayout.EAST);
        row.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { row.setBackground(AgentTheme.RAISED); }
            @Override public void mouseExited(MouseEvent e) { row.setBackground(AgentTheme.CARD); }
            @Override public void mouseClicked(MouseEvent e) {
                pop.setVisible(false);
                working.add(new AiTypes.Provider(preset.id(), preset.label(), preset.kind(),
                        preset.baseUrl(), "", preset.model(), preset.embeddingModel(), false));
                rebuildRows();
                refreshCount();
                selectProvider(preset.id());
                showNote(Lang.t("Preset added - set the token and enable it.", "Preset adicionado - defina o token e ative."), false);
            }
        });
        return row;
    }

    private void saveAll() {
        // The presets are born disabled; saving with none enabled is the state
        // where the agent cannot run at all, so it deserves a gate, not a
        // silent "saved".
        if (working.stream().noneMatch(AiTypes.Provider::enabled)
                && !confirm(this, Lang.t("No providers enabled", "Nenhum provedor habilitado"),
                    Lang.t("No enabled provider: the agent cannot run missions. Save this way anyway?",
                           "Nenhum provedor habilitado: o agente não vai rodar missões. Salvar assim mesmo?"))) {
            return;
        }
        try {
            List<AiTypes.Provider> out = new ArrayList<>(working);
            delegate.saveProviders(out, defaultId);
            showNote(Lang.t("Providers saved.", "Provedores salvos."), false);
        } catch (RuntimeException ex) {
            String m = ex.getMessage();
            showNote(Lang.t("Failed to save: ", "Falha ao salvar: ")
                    + clip(m == null || m.isBlank() ? ex.getClass().getSimpleName() : m, 80), true);
        }
        refreshCount();
    }

    private void showNote(String text, boolean bad) {
        note.setText(text);
        note.setForeground(bad ? AgentTheme.ERROR : AgentTheme.OK);
        noteTimer.stop();
        if (text != null && !text.isEmpty()) noteTimer.start();
    }

    private void refreshCount() {
        long n = working.stream().filter(AiTypes.Provider::enabled).count();
        providerCount.setText(n + Lang.t(" enabled of ", " ativo(s) de ") + working.size()
                + (n == 0 ? Lang.t(" - the agent cannot run", " - o agente não funciona") : ""));
        providerCount.setForeground(n == 0 ? AgentTheme.WARN : AgentTheme.FAINT);
    }

    // ── provider list rows ────────────────────────────────────────────────────

    private void rebuildRows() {
        listColumn.removeAll();
        for (AiTypes.Provider p : working) listColumn.add(providerRow(p));
        listColumn.add(Box.createVerticalGlue());
        listColumn.revalidate();
        listColumn.repaint();
    }

    private JComponent providerRow(AiTypes.Provider p) {
        boolean sel = p.id().equals(selectedId);
        JPanel row = new JPanel(new BorderLayout(8, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(sel ? AgentTheme.TINT_ACCENT : AgentTheme.PANEL);
                g2.fillRect(0, 0, getWidth(), getHeight());
                if (sel) {
                    g2.setColor(AgentTheme.ACCENT);
                    g2.fillRect(0, 0, 2, getHeight());
                }
                g2.dispose();
                super.paintComponent(g);
            }

            // Height from the laid-out content: the model sub-line was cut
            // mid-character by the old fixed 46px at larger fonts.
            @Override public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                d.width = Math.max(280, d.width);
                d.height = Math.max(46, d.height);
                return d;
            }
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, Math.max(46, super.getPreferredSize().height));
            }
        };
        row.setOpaque(false);
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JPanel mid = new JPanel();
        mid.setOpaque(false);
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
        JLabel name = AgentTheme.bold(p.label() == null ? p.id() : p.label());
        name.setForeground(p.enabled() ? AgentTheme.TEXT : AgentTheme.MUTED);
        JLabel sub = AgentTheme.monoSmall(clip((p.model() == null ? "" : p.model()), 22)
                + (p.apiKey() == null || p.apiKey().isEmpty() ? "" : " · token ok"));
        sub.setForeground(p.enabled() ? AgentTheme.FAINT : AgentTheme.MUTED);
        mid.add(Box.createVerticalGlue());
        mid.add(name);
        mid.add(sub);
        mid.add(Box.createVerticalGlue());

        JLabel dot = new JLabel(AgentTheme.dot(p.enabled() ? AgentTheme.OK : AgentTheme.FAINT));
        dot.setToolTipText(p.enabled() ? Lang.t("enabled", "habilitado") : Lang.t("disabled", "desabilitado"));

        JButton star = new JButton(p.id().equals(defaultId)
                ? AgentIcons.starFill(13, AgentTheme.WARN)
                : AgentIcons.star(13, AgentTheme.FAINT));
        star.setToolTipText(p.id().equals(defaultId) ? Lang.t("default provider", "provedor padrão") : Lang.t("make default", "tornar padrão"));
        styleIconButton(star);
        star.addActionListener(e -> {
            defaultId = p.id();
            rebuildRows();
            showNote(Lang.t("Default: ", "Padrão: ") + (p.label() == null ? p.id() : p.label())
                    + Lang.t(" - save to confirm.", " - salve para confirmar."), false);
        });

        row.add(dot, BorderLayout.WEST);
        row.add(mid, BorderLayout.CENTER);
        row.add(star, BorderLayout.EAST);
        row.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { selectProvider(p.id()); }
        });
        return row;
    }

    private void styleIconButton(JButton b) {
        b.setFocusable(true); // an edit/star/delete action stays keyboard-reachable
        b.setOpaque(false);
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

    private void selectProvider(String id) {
        selectedId = id;
        AiTypes.Provider p = selected();
        if (p == null) {
            editorCards.show(editorHost, "empty");
        } else {
            fillEditor(p);
            editorCards.show(editorHost, "form");
        }
        rebuildRows();
    }

    // ── sections grid ─────────────────────────────────────────────────────────

    private JComponent sectionsGrid() {
        // GridLayout sums the widest cell into the minimum width; under
        // BoxLayout that minimum would push the whole grid past the dialog's
        // right edge. Keep the height honest, let the width shrink and the
        // inner scrolls do their job.
        JPanel grid = new JPanel(new GridLayout(2, 2, 12, 12)) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
            @Override public Dimension getMinimumSize() {
                return new Dimension(0, getPreferredSize().height);
            }
        };
        grid.setOpaque(false);
        grid.setAlignmentX(LEFT_ALIGNMENT);
        grid.add(agentCard());
        grid.add(memoryCard());
        grid.add(ragCard());
        grid.add(browserCard());
        return grid;
    }

    private JComponent sectionHead(String title, String sub) {
        Box head = Box.createHorizontalBox();
        head.add(AgentTheme.bold(title));
        head.add(Box.createHorizontalGlue());
        JPanel col = new JPanel();
        col.setOpaque(false);
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        col.add(head);
        JLabel s = AgentTheme.muted(sub);
        s.setForeground(AgentTheme.FAINT);
        col.add(Box.createVerticalStrut(2));
        col.add(s);
        return col;
    }

    private JComponent agentCard() {
        JPanel card = AgentTheme.card();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        card.add(sectionHead(Lang.t("Agent", "Agente"), Lang.t("values used by new missions", "valores usados por missões novas")));
        card.add(Box.createVerticalStrut(12));

        Box modeRow = Box.createHorizontalBox();
        JLabel modeCap = AgentTheme.monoSmall(Lang.t("initial mode", "modo inicial"));
        modeCap.setForeground(AgentTheme.FAINT);
        modeRow.add(modeCap);
        modeRow.add(Box.createHorizontalStrut(10));
        int idx = 0;
        SessionMode def = delegate.defaultMode();
        for (int i = 0; i < MODES.length; i++) if (MODES[i] == def) idx = i;
        modeCombo = new AgentTheme.AgentCombo(List.of(MODE_LABELS), idx);
        modeCombo.prefix(Lang.t("mode: ", "modo: "));
        modeCombo.onSelect = i -> {
            modeCombo.setMaximumSize(modeCombo.getPreferredSize()); // hug the newly picked label
            delegate.saveDefaultMode(MODES[Math.max(0, Math.min(MODES.length - 1, i))]);
        };
        modeCombo.setMaximumSize(modeCombo.getPreferredSize()); // a select hugs its label
        modeRow.add(modeCombo);
        modeRow.add(Box.createHorizontalGlue());
        card.add(modeRow);
        card.add(Box.createVerticalStrut(12));

        Box iterRow = Box.createHorizontalBox();
        JLabel iterCap = AgentTheme.monoSmall(Lang.t("iterations per turn", "iterações por turno"));
        iterCap.setForeground(AgentTheme.FAINT);
        iterRow.add(iterCap);
        iterRow.add(Box.createHorizontalStrut(10));
        iterField = AgentTheme.monoField("", 3);
        iterField.setText(String.valueOf(delegate.maxIterations()));
        lastValidIterations = Math.max(30, Math.min(1000, delegate.maxIterations()));
        // One size for min/preferred/max, holding four digits at any theme font
        // size: when the row gets tight, the BoxLayout shrinks a field whose
        // minimum is free down to its insets and the value disappears. The size
        // below is one the layout cannot take away.
        java.awt.Insets iterInsets = iterField.getInsets();
        int iterWidth = Math.max(56, iterField.getFontMetrics(iterField.getFont())
                .stringWidth("1000") + iterInsets.left + iterInsets.right + 6);
        Dimension iterSize = new Dimension(iterWidth, Math.max(24, iterField.getPreferredSize().height));
        iterField.setPreferredSize(iterSize);
        iterField.setMinimumSize(iterSize);
        iterField.setMaximumSize(iterSize);
        iterField.setToolTipText(Lang.t("Iterations the agent may chain per turn (30 to 1000). Save to apply.",
                "Iterações que o agente pode encadear por turno (30 a 1000). Salve para aplicar."));
        JButton minus = AgentTheme.button("−", null, AgentTheme.BtnStyle.GHOST);
        minus.setPreferredSize(new Dimension(28, Math.max(24, minus.getPreferredSize().height)));
        minus.setMaximumSize(minus.getPreferredSize()); // hug - BoxLayout would stretch it
        JButton plus = AgentTheme.button("+", null, AgentTheme.BtnStyle.GHOST);
        plus.setPreferredSize(new Dimension(28, Math.max(24, plus.getPreferredSize().height)));
        plus.setMaximumSize(plus.getPreferredSize()); // hug - BoxLayout would stretch it
        minus.addActionListener(e -> setIterations(parseIterations() - 1));
        plus.addActionListener(e -> setIterations(parseIterations() + 1));
        // A typed value commits on Enter or when the field loses focus, not only
        // via +/−. A non-numeric field is left as it is: Save flags it, and the
        // normalisation here must not turn wrong input into a saved value.
        iterField.addActionListener(e -> setIterations(parseIterations()));
        iterField.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent e) {
                try { Integer.parseInt(iterField.getText().trim()); }
                catch (RuntimeException notANumber) { return; }
                setIterations(parseIterations());
            }
        });
        iterRow.add(minus);
        iterRow.add(Box.createHorizontalStrut(4));
        iterRow.add(iterField);
        iterRow.add(Box.createHorizontalStrut(4));
        iterRow.add(plus);
        iterRow.add(Box.createHorizontalStrut(12));
        JButton saveIter = AgentTheme.button(Lang.t("Save configuration", "Salvar configuração"),
                AgentIcons.check(12, AgentTheme.ON_ACCENT), AgentTheme.BtnStyle.PRIMARY);
        JLabel savedIter = AgentTheme.monoSmall("");
        savedIter.setForeground(AgentTheme.OK);
        saveIter.addActionListener(e -> {
            int v;
            try {
                v = Integer.parseInt(iterField.getText().trim());
            } catch (RuntimeException notANumber) {
                // An empty or non-numeric field must not silently save the
                // fallback: restore the stored value and say what is wrong.
                iterField.setText(String.valueOf(delegate.maxIterations()));
                savedIter.setText(Lang.t("type a number", "digite um número"));
                savedIter.setForeground(AgentTheme.WARN);
                savedIter.revalidate(); savedIter.repaint();
                return;
            }
            v = Math.max(30, Math.min(1000, v));
            iterField.setText(String.valueOf(v));
            delegate.saveMaxIterations(v);
            savedIter.setText(Lang.t("Saved ✓", "Salvo ✓"));
            savedIter.setForeground(AgentTheme.OK);
            savedIter.revalidate(); savedIter.repaint();
        });
        iterRow.add(saveIter);
        iterRow.add(Box.createHorizontalStrut(10));
        iterRow.add(savedIter);
        iterRow.add(Box.createHorizontalGlue());
        card.add(iterRow);
        card.add(Box.createVerticalGlue());
        return card;
    }

    /** The typed value, clamped; a non-numeric field counts as its last valid value,
     *  so − / + and a focus change never turn wrong input into the arbitrary floor. */
    private int parseIterations() {
        try {
            int v = Integer.parseInt(iterField.getText().trim());
            v = Math.max(30, Math.min(1000, v));
            lastValidIterations = v;
            return v;
        } catch (RuntimeException e) {
            return lastValidIterations;
        }
    }

    private void setIterations(int n) {
        n = Math.max(30, Math.min(1000, n));
        iterField.setText(String.valueOf(n));
    }

    private JComponent memoryCard() {
        JPanel card = AgentTheme.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        card.add(sectionHead(Lang.t("Memory", "Memória"),
                Lang.t("durable facts the agent has already stored", "fatos duráveis que o agente já gravou")), BorderLayout.NORTH);

        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        list.setOpaque(false);
        List<Map<String, Object>> mems = delegate.memories();
        if (mems.isEmpty()) {
            JLabel empty = AgentTheme.muted(Lang.t("no memories yet - the agent stores durable facts here",
                    "sem memórias ainda - o agente grava fatos duráveis aqui"));
            empty.setAlignmentX(LEFT_ALIGNMENT);
            list.add(empty);
        } else {
            for (Map<String, Object> m : mems) list.add(memoryRow(m));
        }
        JScrollPane sp = AgentTheme.scroll(list, AgentTheme.PANEL);
        sp.setBorder(BorderFactory.createLineBorder(AgentTheme.BORDER_SOFT));
        sp.getViewport().setBorder(null);
        sp.setPreferredSize(new Dimension(0, 96));
        memoryScroll = sp;
        card.add(sp, BorderLayout.CENTER);

        Box south = Box.createHorizontalBox();
        JButton refresh = AgentTheme.button(Lang.t("refresh", "atualizar"), AgentIcons.replay(12, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
        refresh.addActionListener(e -> refreshMemoryList(memoryScroll));
        south.add(refresh);
        south.add(Box.createHorizontalGlue());
        JButton clearAll = AgentTheme.button(Lang.t("Clear all", "Apagar tudo"), AgentIcons.broom(12, AgentTheme.ERROR), AgentTheme.BtnStyle.DANGER);
        clearAll.addActionListener(e -> {
            int n = delegate.memories().size();
            if (n == 0) return;
            if (!confirm(this, Lang.t("Memory", "Memória"),
                    Lang.t("Delete ALL stored memories? This cannot be undone.",
                            "Apagar TODAS as memórias gravadas? Não dá para desfazer."))) return;
            int gone = delegate.clearMemories();
            refreshMemoryList(memoryScroll);
            message(this, Lang.t("Memory", "Memória"),
                    Lang.t("Removed ", "Removidas ") + gone + Lang.t(" memories.", " memórias."), false);
        });
        south.add(clearAll);
        card.add(south, BorderLayout.SOUTH);
        return card;
    }

    private void refreshMemoryList(JScrollPane sp) {
        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        list.setOpaque(false);
        List<Map<String, Object>> mems = delegate.memories();
        if (mems.isEmpty()) {
            JLabel empty = AgentTheme.muted(Lang.t("no memories yet - the agent stores durable facts here",
                    "sem memórias ainda - o agente grava fatos duráveis aqui"));
            list.add(empty);
        } else {
            for (Map<String, Object> m : mems) list.add(memoryRow(m));
        }
        sp.setViewportView(list);
    }

    private JComponent memoryRow(Map<String, Object> m) {
        String id = str(m.get("id"));
        String content = str(m.get("content"));
        Box row = Box.createHorizontalBox();
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));

        JPanel mid = new JPanel();
        mid.setOpaque(false);
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
        // A plain label's minimum width is its full text, and that minimum
        // propagates through the grid to the whole dialog - keep it at the
        // same cap the RAG source rows use (the tooltip carries the rest).
        JLabel text = AgentTheme.label(clip(content == null ? "" : content, 44));
        text.setForeground(AgentTheme.TEXT);
        if (content != null && !content.isEmpty()) text.setToolTipText(content);
        Object tagsObj = m.get("tags");
        List<?> tags = tagsObj instanceof List<?> l ? l : List.of();
        StringBuilder meta = new StringBuilder();
        for (Object t : tags) meta.append(t).append(" · ");
        long ts = tsOf(m.get("createdAt"));
        if (ts > 0) meta.append(AgentTheme.relativeTime(ts));
        JLabel sub = AgentTheme.monoSmall(meta.toString());
        sub.setForeground(AgentTheme.FAINT);
        mid.add(text);
        mid.add(sub);
        row.add(mid);

        JButton edit = new JButton(AgentIcons.pencil(12, AgentTheme.FAINT));
        styleIconButton(edit);
        edit.setToolTipText(Lang.t("edit memory", "editar memória"));
        edit.addActionListener(e -> editMemoryDialog(id, content));
        row.add(edit);
        row.add(Box.createHorizontalStrut(2));

        JButton del = new JButton(AgentIcons.trash(12, AgentTheme.FAINT));
        styleIconButton(del);
        del.setToolTipText(Lang.t("delete memory", "apagar memória"));
        del.addActionListener(e -> {
            if (delegate.deleteMemory(id)) {
                Container parent = row.getParent();
                parent.remove(row);
                parent.revalidate();
                parent.repaint();
            }
        });
        row.add(del);
        row.add(Box.createHorizontalStrut(2));
        return row;
    }

    /** A dark editor for one memory: save writes back through the delegate, cancel discards. */
    private void editMemoryDialog(String id, String initial) {
        Window owner = windowOf(this);
        JDialog d = new JDialog(owner, Lang.t("Edit memory", "Editar memória"), Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(AgentTheme.BG);
        root.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));

        JTextArea area = new JTextArea(initial == null ? "" : initial, 7, 44);
        area.setBackground(AgentTheme.PANEL);
        area.setForeground(AgentTheme.TEXT);
        area.setCaretColor(AgentTheme.ACCENT);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(AgentTheme.MONO);
        area.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(AgentTheme.BORDER_SOFT),
                BorderFactory.createEmptyBorder(8, 8, 8, 8)));
        JScrollPane sp = new JScrollPane(area);
        sp.setBorder(null);
        root.add(sp, BorderLayout.CENTER);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false);
        JButton cancel = AgentTheme.button(Lang.t("cancel", "cancelar"), null, AgentTheme.BtnStyle.GHOST);
        cancel.addActionListener(e -> d.dispose());
        JButton save = AgentTheme.button(Lang.t("save", "salvar"), null, AgentTheme.BtnStyle.PRIMARY);
        save.addActionListener(e -> {
            String text = area.getText();
            if (text.strip().isEmpty()) {
                message(d, Lang.t("Edit memory", "Editar memória"),
                        Lang.t("The memory text is empty.", "O texto da memória está vazio."), true);
                return;
            }
            if (delegate.updateMemory(id, text)) {
                d.dispose();
                refreshMemoryList(memoryScroll);
            } else {
                message(d, Lang.t("Edit memory", "Editar memória"),
                        Lang.t("Could not save the change - the memory no longer exists.",
                                "Não foi possível salvar - a memória não existe mais."), true);
            }
        });
        btns.add(cancel);
        btns.add(save);
        root.add(btns, BorderLayout.SOUTH);

        d.setContentPane(root);
        d.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.set.mem.esc");
        d.getRootPane().getActionMap().put("agent.set.mem.esc", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { d.dispose(); }
        });
        d.pack();
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
    }

    private JComponent ragCard() {
        JPanel card = AgentTheme.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        card.add(sectionHead("RAG", Lang.t("hybrid search (lexical BM25 + vectors) over ingested documents",
                "pesquisa híbrida (BM25 lexical + vetores) sobre documentos ingeridos")), BorderLayout.NORTH);

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        ragStatsLine = AgentTheme.monoSmall("");
        ragStatsLine.setForeground(AgentTheme.FAINT);
        ragStatsLine.setAlignmentX(LEFT_ALIGNMENT);
        center.add(ragStatsLine);
        center.add(Box.createVerticalStrut(6));

        ragList = new JPanel();
        ragList.setLayout(new BoxLayout(ragList, BoxLayout.Y_AXIS));
        ragList.setOpaque(false);
        ragScroll = AgentTheme.scroll(ragList, AgentTheme.PANEL);
        ragScroll.setBorder(BorderFactory.createLineBorder(AgentTheme.BORDER_SOFT));
        ragScroll.getViewport().setBorder(null);
        ragScroll.setPreferredSize(new Dimension(0, 96));
        ragScroll.setAlignmentX(LEFT_ALIGNMENT);
        center.add(ragScroll);
        card.add(center, BorderLayout.CENTER);

        Box south = Box.createHorizontalBox();
        JButton ingest = AgentTheme.button(Lang.t("Ingest document...", "Ingerir documento..."), AgentIcons.rag(12, AgentTheme.TOOL), AgentTheme.BtnStyle.GHOST);
        ingest.addActionListener(e -> pickRagFile());
        south.add(ingest);
        south.add(Box.createHorizontalStrut(6));
        JButton reingest = AgentTheme.button(Lang.t("Re-ingest KB", "Re-ingerir base"), AgentIcons.replay(12, AgentTheme.MUTED), AgentTheme.BtnStyle.PLAIN);
        reingest.setToolTipText(Lang.t("Re-indexes the bundled knowledge base - duplicates are skipped.",
                "Reindexa a base de conhecimento embutida - duplicados são pulados."));
        reingest.addActionListener(e -> {
            try {
                int n = delegate.reingestRag();
                rebuildRagList();
                message(this, "RAG", Lang.t("KB re-indexed: ", "Base reindexada: ") + n
                        + Lang.t(" new chunks (duplicates skipped).", " novos trechos (duplicados pulados)."), false);
            } catch (RuntimeException ex) {
                message(this, "RAG", Lang.t("Re-ingest failed: ", "Falha ao re-ingerir: ") + reasonOf(ex), true);
            }
        });
        south.add(reingest);
        south.add(Box.createHorizontalGlue());
        JButton clearAll = AgentTheme.button(Lang.t("Clear all", "Apagar tudo"), AgentIcons.broom(12, AgentTheme.ERROR), AgentTheme.BtnStyle.DANGER);
        clearAll.addActionListener(e -> {
            Map<String, Object> st = delegate.ragStats();
            long n = st.get("chunks") instanceof Number num ? num.longValue() : 0;
            if (n == 0) return;
            if (!confirm(this, "RAG",
                    Lang.t("Delete ALL ingested sources (" + n + " chunks)? This cannot be undone.",
                            "Apagar TODAS as fontes ingeridas (" + n + " trechos)? Não dá para desfazer."))) return;
            int gone = delegate.clearRag();
            rebuildRagList();
            message(this, "RAG", Lang.t("Removed ", "Removidos ") + gone + Lang.t(" chunks.", " trechos."), false);
        });
        south.add(clearAll);
        card.add(south, BorderLayout.SOUTH);

        rebuildRagList();
        return card;
    }

    /** Rebuilds the source list, the totals line and the retrieval-mode indicator. */
    private void rebuildRagList() {
        ragStatsLine.setText(ragStatsText());
        ragList.removeAll();
        List<Map<String, Object>> sources = delegate.ragSources();
        if (sources.isEmpty()) {
            JLabel empty = AgentTheme.muted(Lang.t("no sources ingested yet - add a document below",
                    "nenhuma fonte ingerida ainda - adicione um documento abaixo"));
            empty.setAlignmentX(LEFT_ALIGNMENT);
            ragList.add(empty);
        } else {
            for (Map<String, Object> s : sources) ragList.add(ragSourceRow(s));
        }
        ragList.revalidate();
        ragList.repaint();
        ragScroll.revalidate();
        ragScroll.repaint();
    }

    /** "238 chunks · 4 sources · hybrid (BM25 + vector)" - mode bilingual. */
    private String ragStatsText() {
        Map<String, Object> st = delegate.ragStats();
        long chunks = st.get("chunks") instanceof Number n ? n.longValue() : 0;
        long sources = st.get("sources") instanceof Number n ? n.longValue() : 0;
        return chunks + Lang.t(" chunks · ", " trechos · ") + sources + Lang.t(" sources · ", " fontes · ")
                + modeLabel(st.get("mode"));
    }

    private static String modeLabel(Object mode) {
        String m = String.valueOf(mode);
        return switch (m) {
            case "BM25" -> Lang.t("lexical only (BM25)", "somente lexical (BM25)");
            case "VECTOR" -> Lang.t("vector only", "somente vetorial");
            case "HYBRID" -> Lang.t("hybrid (BM25 + vector)", "híbrida (BM25 + vetorial)");
            default -> Lang.t("unavailable", "indisponível");
        };
    }

    private JComponent ragSourceRow(Map<String, Object> s) {
        String name = str(s.get("source"));
        long chunks = s.get("chunks") instanceof Number n ? n.longValue() : 0;
        long chars = s.get("chars") instanceof Number n ? n.longValue() : 0;
        Box row = Box.createHorizontalBox();
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));

        JPanel mid = new JPanel();
        mid.setOpaque(false);
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
        JLabel title = AgentTheme.label(clip(name == null ? "" : name, 44));
        title.setForeground(AgentTheme.TEXT);
        if (name != null && !name.isEmpty()) title.setToolTipText(name);
        JLabel sub = AgentTheme.monoSmall(chunks + Lang.t(" chunks · ~", " trechos · ~")
                + (chars + 1023) / 1024 + Lang.t(" KB", " KB"));
        sub.setForeground(AgentTheme.FAINT);
        mid.add(title);
        mid.add(sub);
        row.add(mid);

        JButton del = new JButton(AgentIcons.trash(12, AgentTheme.FAINT));
        styleIconButton(del);
        del.setToolTipText(Lang.t("delete this source", "apagar esta fonte"));
        del.addActionListener(e -> {
            if (delegate.deleteRagSource(name)) rebuildRagList();
        });
        row.add(del);
        row.add(Box.createHorizontalStrut(2));
        return row;
    }

    private static String reasonOf(RuntimeException ex) {
        String m = ex.getMessage();
        return m == null || m.isBlank() ? ex.getClass().getSimpleName() : m;
    }

    private void pickRagFile() {
        JFileChooser ch = new JFileChooser();
        ch.setDialogTitle(Lang.t("Document for RAG", "Documento para o RAG"));
        ch.setMultiSelectionEnabled(false);
        ch.setAcceptAllFileFilterUsed(false);
        ch.addChoosableFileFilter(new FileFilter() {
            @Override public boolean accept(File f) {
                if (f.isDirectory()) return true;
                String n = f.getName().toLowerCase(Locale.ROOT);
                return n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".markdown") || n.endsWith(".json")
                        || n.endsWith(".csv") || n.endsWith(".log") || n.endsWith(".html") || n.endsWith(".xml")
                        || n.endsWith(".java") || n.endsWith(".py") || n.endsWith(".js") || n.endsWith(".ts");
            }
            @Override public String getDescription() {
                return Lang.t("Text and code (txt, md, json, csv, log, html, xml, sources)",
                        "Texto e código (txt, md, json, csv, log, html, xml, fontes)");
            }
        });
        if (ch.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = ch.getSelectedFile();
            if (f != null) {
                try {
                    delegate.ingestRag(f.toPath());
                    rebuildRagList();
                } catch (RuntimeException ex) {
                    String m = ex.getMessage();
                    message(this, "RAG", Lang.t("Ingest failed: ", "Falha na ingestão: ")
                            + (m == null ? ex.getClass().getSimpleName() : m), true);
                }
            }
        }
    }

    private JComponent browserCard() {
        JPanel card = AgentTheme.card();
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        card.add(sectionHead(Lang.t("Browser", "Navegador"),
                Lang.t("profile the agent controls during missions", "perfil controlado pelo agente nas missões")), BorderLayout.NORTH);
        JLabel body = AgentTheme.html("<div style='width:360px'>" + Lang.t(
                "Clears history, cookies and storage of the browser the agent uses in the <b>browser_*</b> tools.",
                "Apaga histórico, cookies e armazenamento do navegador que o agente usa nas ferramentas <b>browser_*</b>.") + "</div>");
        body.setForeground(AgentTheme.MUTED);
        body.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
        card.add(body, BorderLayout.CENTER);
        JButton clear = AgentTheme.button(Lang.t("Clear browser data", "Limpar dados do navegador"), AgentIcons.browser(12, AgentTheme.ERROR), AgentTheme.BtnStyle.DANGER);
        clear.addActionListener(e -> {
            if (confirm(this, Lang.t("Browser", "Navegador"),
                    Lang.t("Delete history, cookies and storage of the browser controlled by the agent?",
                            "Apagar histórico, cookies e armazenamento do navegador controlado pelo agente?"))) {
                delegate.clearBrowserData();
            }
        });
        card.add(clear, BorderLayout.SOUTH);
        return card;
    }

    // ── state helpers ─────────────────────────────────────────────────────────

    private void loadWorking() {
        try {
            List<AiTypes.Provider> all = delegate.loadProviders();
            working = all == null ? new ArrayList<>() : new ArrayList<>(all);
        } catch (RuntimeException e) {
            working = new ArrayList<>();
        }
        defaultId = null;
        try {
            defaultId = delegate.defaultProviderId();
            if (defaultId != null && indexOf(defaultId) < 0) defaultId = null;
        } catch (RuntimeException ignored) { }
        if (defaultId == null) {
            for (AiTypes.Provider p : working) {
                if (p.enabled()) { defaultId = p.id(); break; }
            }
        }
        selectedId = working.isEmpty() ? null : working.get(0).id();
    }

    private AiTypes.Provider selected() {
        if (selectedId == null) return null;
        int i = indexOf(selectedId);
        return i >= 0 ? working.get(i) : null;
    }

    private int indexOf(String id) {
        if (id == null) return -1;
        for (int i = 0; i < working.size(); i++) {
            if (id.equals(working.get(i).id())) return i;
        }
        return -1;
    }

    private static Window windowOf(Component c) {
        while (c != null && !(c instanceof Window)) c = c.getParent();
        return (Window) c;
    }

    private static String str(Object v) { return v instanceof String s ? s : null; }

    private static long tsOf(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s && !s.isEmpty()) {
            try { return java.time.Instant.parse(s).toEpochMilli(); } catch (RuntimeException ignore) { }
            try {
                return java.time.LocalDateTime.parse(s)
                        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            } catch (RuntimeException ignore) { }
        }
        return 0L;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max - 1) + "..." : s;
    }
}
