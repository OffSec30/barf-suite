package barfsuite.agent.ui;

import barfsuite.agent.AgentToolRegistry;
import barfsuite.agent.SessionMode;
import barfsuite.ai.AiTypes;
import barfsuite.ui.Lang;

import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.*;
import java.awt.event.*;

/**
 * multi-line input inside the signature gradient frame (violet↔green, brighter
 * on focus), the mode pill with its popover (Safe / Operational / Full
 * Access - #Pwn3dAll with the skull confirm), the provider select, and the send
 * button that morphs into steer (↪) while a turn runs, next to "stop". Enter
 * sends, Shift+Enter newlines, Esc stops the turn (or just closes the popover).
 * A 20s watchdog releases a stuck send. Every send is sovereign: the session
 * is born with the full tool set (no tool-less chat mode exists).
 */
public final class AgentComposer extends JPanel {
    public static final long serialVersionUID = 2391722654828778958L;

    /** What the composer asks the tool window to do. */
    public interface Delegate {
        /** Enter / ↪ pressed: new send when idle, steer when a turn is active. */
        void onSubmit(String text, boolean turnActive);
        /** "parar" (or Esc during a turn). */
        void onStop();
        /** Mode picked in the popover (TOTAL only after the skull confirm). */
        void onModeChange(SessionMode mode);
        /** Provider picked in the select. */
        void onProviderChange(String providerId);
    }

    private final Delegate delegate;

    private SessionMode mode = SessionMode.SEGURO;
    private boolean turnActive;
    private boolean sending;
    private boolean modeOpen;

    private JTextArea input;
    private ModePill pill;
    private AgentTheme.AgentCombo providerCombo;
    private java.util.List<AiTypes.Provider> providers = java.util.List.of();
    private java.util.List<String> providerIds = java.util.List.of();
    private JButton stopBtn;
    private SendButton sendBtn;
    private final JLabel hint = AgentTheme.muted("");
    private final Timer hintTimer = new Timer(4500, e -> { hint.setText(""); revalidate(); repaint(); });
    private final Timer watchdog = new Timer(20_000, e -> {
        if (!sending) return;
        sending = false;
        updateChrome();
        showHint(Lang.t("Send not confirmed by the engine in 20 s - composer released.",
                "Envio não confirmado pelo motor em 20 s - composer liberado."));
    });
    private final boolean[] focused = {false};
    private JComponent frame;

    /** An item attached from a suite tab ("Send to Agent"): origin label + raw texts. */
    public record Attachment(String origin, String request, String response) {}

    private Attachment attachment;
    private JPanel chipRow;

    public AgentComposer(Delegate delegate) {
        this.delegate = delegate;
        hintTimer.setRepeats(false);
        watchdog.setRepeats(false);
        buildUi();
        updateChrome();
    }

    // ── public state ─────────────────────────────────────────────────────────

    public void setTurnActive(boolean active) {
        this.turnActive = active;
        updateChrome();
    }

    public void setSending(boolean sending) {
        this.sending = sending;
        watchdog.stop();
        if (sending) watchdog.start(); // the watchdog releases the composer after 20 s
        updateChrome();
    }

    public void setMode(SessionMode m) {
        this.mode = m == null ? SessionMode.SEGURO : m;
        pill.modeChanged();
        updateChrome();
    }

    public SessionMode mode() { return mode; }

    /** Rebuild the provider select (labels + ids); keeps the selection when possible. */
    public void setProviders(java.util.List<AiTypes.Provider> providers, String selectedId) {
        this.providers = providers == null ? java.util.List.of() : providers;
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<String> ids = new java.util.ArrayList<>();
        int sel = 0;
        for (AiTypes.Provider p : this.providers) {
            labels.add(p.label());
            ids.add(p.id());
            if (p.id() != null && p.id().equals(selectedId)) sel = ids.size() - 1;
        }
        this.providerIds = ids;
        // AgentCombo is built once; rebuild its options through a fresh instance.
        wrapCombo(labels, sel);
        // Hide the replacement too - the old combo is discarded either way.
        providerCombo.setVisible(!labels.isEmpty());
        revalidate();
        repaint();
    }

    public String selectedProviderId() {
        int i = providerCombo.selectedIndex();
        return i >= 0 && i < providerIds.size() ? providerIds.get(i) : null;
    }

    private void wrapCombo(java.util.List<String> labels, int sel) {
        // Replace the combo in place: record its index first, or the fresh combo
        // lands at the end of the box, right of the glue and the send button.
        Container parent = providerCombo.getParent();
        int at = parent == null ? -1 : parent.getComponentZOrder(providerCombo);
        if (parent != null) {
            parent.remove(providerCombo);
        }
        AgentTheme.AgentCombo fresh = new AgentTheme.AgentCombo(labels, Math.max(0, sel));
        fresh.prefix(Lang.t("provider: ", "prov: "));
        fresh.setToolTipText(Lang.t("Direct-chat provider", "Provedor do chat direto"));
        fresh.onSelect = i -> {
            fresh.setMaximumSize(fresh.getPreferredSize()); // hug the newly picked label
            delegate.onProviderChange(i >= 0 && i < providerIds.size() ? providerIds.get(i) : null);
        };
        this.providerCombo = fresh;
        fresh.setMaximumSize(fresh.getPreferredSize()); // a select hugs its label
        if (parent != null) {
            if (at >= 0) parent.add(fresh, at);
            else parent.add(fresh);
            parent.revalidate();
            parent.repaint();
        }
    }

    public void setPlaceholder(String ph) {
        input.putClientProperty("agent.placeholder", ph);
        input.repaint();
    }

    public String text() { return input.getText(); }

    public void setText(String t) {
        input.setText(t == null ? "" : t);
        input.requestFocusInWindow();
        input.setCaretPosition(input.getDocument().getLength());
    }

    public void clear() {
        input.setText("");
        updateChrome();
    }

    // ── attachment ("Send to Agent" from any suite tab) ──────────────────────

    /**
     * The red team analyses the whole response (headers + body, including large
     * binaries and listings) - the "Send to Agent" attachment carries request AND
     * response complete, up to 32KB each; beyond that it truncates with an honest warning.
     */
    private static final int ATTACH_CAP = 32 * 1024;

    private static String str(String s) { return s == null ? "" : s; }

    private static String clipped(String s) {
        if (s == null) return "";
        // Cut by UTF-8 bytes (never tears a code point) and warn bilingually.
        return s.length() <= ATTACH_CAP ? s
                : AgentToolRegistry.sliceUtf8(s, ATTACH_CAP)
                    + Lang.t("\n... [truncated at ", "\n... [truncado em ") + ATTACH_CAP + " bytes]";
    }

    /** Attach one suite item, replacing any previous; the chip appears above the input (EDT). */
    public void setAttachment(Attachment a) {
        this.attachment = a == null || (str(a.request()).isEmpty() && str(a.response()).isEmpty()) ? null : a;
        rebuildChip();
    }

    public Attachment attachment() { return attachment; }

    /** The send text: the attachment block ahead of what the operator typed. */
    private String composed() {
        String text = input.getText().trim();
        if (attachment == null) return text;
        StringBuilder sb = new StringBuilder();
        sb.append("[ATTACHED REQUEST - origin: ").append(attachment.origin()).append("]\n");
        if (!str(attachment.request()).isEmpty()) sb.append(clipped(attachment.request())).append('\n');
        if (!str(attachment.response()).isEmpty())
            sb.append("\n[ATTACHED RESPONSE]\n").append(clipped(attachment.response())).append('\n');
        sb.append("[/ATTACHED REQUEST]\n\n").append(text);
        return sb.toString();
    }

    private void rebuildChip() {
        if (chipRow == null) return;
        chipRow.removeAll();
        if (attachment == null) {
            chipRow.setVisible(false);
        } else {
            chipRow.setVisible(true);
            String origin = str(attachment.origin());
            String shown = origin.length() > 80 ? origin.substring(0, 80) + "..." : origin;
            JLabel label = new JLabel(Lang.t("attached: ", "anexo: ") + shown);
            label.setFont(AgentTheme.UI_SMALL);
            label.setForeground(AgentTheme.TEXT);
            label.setToolTipText(Lang.t("Attached from a suite tab - goes with the next message; × removes it.",
                    "Anexado de uma aba da suite - vai junto na próxima mensagem; × remove.")
                    + (shown.length() < origin.length() ? "\n" + origin : ""));
            label.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 2));
            chipRow.add(label);
            JButton remove = AgentTheme.button("×", null, AgentTheme.BtnStyle.GHOST);
            remove.setFont(AgentTheme.UI_SMALL);
            remove.setMargin(new Insets(0, 6, 0, 6));
            remove.setToolTipText(Lang.t("Remove the attachment", "Remover o anexo"));
            remove.addActionListener(e -> setAttachment(null));
            chipRow.add(remove);
        }
        chipRow.revalidate();
        chipRow.repaint();
        revalidate();
        repaint();
    }

    public void requestInputFocus() { input.requestFocusInWindow(); }

    /** Transient warn line above the controls (watchdog, ack errors). */
    public void showHint(String text) {
        // The hint keeps its slot in the layout (empty when idle) so the composer's
        // height doesn't jump by a line when it appears. Long warnings are
        // clipped to one line; the full text rides on a tooltip.
        if (text != null && text.length() > 120) {
            hint.setToolTipText(text);
            text = text.substring(0, 120) + "...";
        } else {
            hint.setToolTipText(null);
        }
        hint.setText(text);
        hintTimer.stop();
        hintTimer.start();
        revalidate();
        repaint();
    }

    // ── ui ───────────────────────────────────────────────────────────────────

    private void buildUi() {
        setLayout(new BorderLayout());
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 16, 14, 16));

        JPanel inner = new AgentTheme.Card(AgentTheme.CARD, new Color(0, 0, 0, 0));
        inner.setLayout(new BorderLayout(0, 2));

        // The attachment chip's slot: empty and invisible until "Send to Agent" fills it.
        chipRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        chipRow.setOpaque(false);
        chipRow.setBorder(BorderFactory.createEmptyBorder(6, 8, 0, 8));
        chipRow.setVisible(false);
        inner.add(chipRow, BorderLayout.NORTH);

        input = barfsuite.ui.Ui.undoable(AgentTheme.area(Lang.t("Describe the mission's goal... (Enter to send)",
                "Descreva o objetivo da missão... (Enter envia)"), 2));
        input.setBorder(BorderFactory.createEmptyBorder(8, 12, 2, 12));
        // Typing on a toolkit that drops the keysym conversion is covered by
        // the global TypedFallback, which sees the event before this field and
        // inserts into whatever text component holds the focus. A scoped
        // listener here would double-insert with it (probe-proven), so the
        // field keeps only its bindings.
        input.addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent e) { focused[0] = true; frame.repaint(); }
            @Override public void focusLost(FocusEvent e) { focused[0] = false; frame.repaint(); }
        });
        InputMap im = input.getInputMap();
        ActionMap am = input.getActionMap();
        // A textarea swallows TAB as an insert-tab character and traps the
        // keyboard inside the composer: give the key back its traversal duty.
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "agent.tab.next");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, java.awt.event.InputEvent.SHIFT_DOWN_MASK), "agent.tab.prev");
        am.put("agent.tab.next", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusNextComponent();
            }
        });
        am.put("agent.tab.prev", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusPreviousComponent();
            }
        });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "agent.submit");
        am.put("agent.submit", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { submit(); }
        });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.esc");
        am.put("agent.esc", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                if (modeOpen) {
                    closeModePop();
                } else if (turnActive) {
                    delegate.onStop();
                }
            }
        });
        inner.add(input, BorderLayout.CENTER);

        // Controls row.
        JPanel controls = new JPanel();
        controls.setOpaque(false);
        controls.setLayout(new BoxLayout(controls, BoxLayout.X_AXIS));
        controls.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));

        // The hint stays in the layout with empty text - reserving its line keeps
        // the composer height stable when warnings appear.
        hint.setBorder(BorderFactory.createEmptyBorder(2, 12, 0, 12));

        pill = new ModePill();
        controls.add(pill);
        controls.add(Box.createHorizontalStrut(6));

        providerCombo = new AgentTheme.AgentCombo(java.util.List.of("-"), 0);
        providerCombo.setVisible(false);
        providerCombo.setMaximumSize(providerCombo.getPreferredSize()); // hug - BoxLayout would stretch it
        controls.add(providerCombo);

        controls.add(Box.createHorizontalGlue());

        stopBtn = AgentTheme.button(Lang.t("stop", "parar"), AgentIcons.stop(12, AgentTheme.ERROR), AgentTheme.BtnStyle.DANGER);
        stopBtn.setToolTipText(Lang.t("Stop turn (Esc)", "Interromper turno (Esc)"));
        stopBtn.addActionListener(e -> delegate.onStop());
        stopBtn.setMaximumSize(stopBtn.getPreferredSize()); // hug - BoxLayout would stretch it
        controls.add(stopBtn);
        controls.add(Box.createHorizontalStrut(6));

        sendBtn = new SendButton();
        controls.add(sendBtn);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(hint, BorderLayout.NORTH);
        south.add(controls, BorderLayout.CENTER);
        inner.add(south, BorderLayout.SOUTH);

        frame = AgentTheme.gradientFrame(inner, focused);
        add(frame, BorderLayout.CENTER);
    }

    private void updateChrome() {
        String ph = turnActive
                ? Lang.t("Turn running - Enter steers (\u21AA injects into the turn)...",
                        "Turno em execução - Enter steera (\u21AA injeta no turno)...")
                : Lang.t("Describe the mission's goal... (Enter to send)",
                        "Descreva o objetivo da missão... (Enter envia)");
        setPlaceholder(ph);
        stopBtn.setVisible(turnActive);
        sendBtn.turnChanged();
        syncSendEnabled();
        pill.repaint();
        revalidate();
        repaint();
    }

    /** The keystroke path: only the send button's gate can change. The full
     *  chrome rebuild here made the composer lay out and repaint per character. */
    private void syncSendEnabled() {
        boolean canSend = !input.getText().trim().isEmpty() && (!sending || turnActive);
        if (canSend != sendBtn.isEnabled()) sendBtn.setEnabled(canSend);
    }

    private void submit() {
        String text = input.getText().trim();
        if (text.isEmpty()) return;
        if (sending && !turnActive) return; // send in flight - don't duplicate
        String out = composed();
        // Held until the send resolves: a refusal or a throw puts it back
        // (restorePending) instead of costing the operator the typed mission.
        // A fresh submit overwrites it, so it can never resurrect stale text.
        pendingTyped = text;
        pendingAttachment = attachment;
        if (turnActive) {
            delegate.onSubmit(out, true);
            input.setText("");
            setAttachment(null);
        } else {
            delegate.onSubmit(out, false);
            input.setText("");
            setAttachment(null);
            setSending(true); // watchdog until the ack returns
        }
    }

    /** The mission text the in-flight submit held, put back on refusal/failure (EDT). */
    private String pendingTyped;
    private Attachment pendingAttachment;

    /**
     * Restores what the last submit carried - the typed text into the input
     * (focused, caret at the end) and its attachment back on the chip row.
     * The tool window calls this on the paths where the engine refused or the
     * send threw, so a refused mission is edited and resent, never retyped.
     * Consumed on use; a stuck send just leaves the text held (the composer's
     * 20 s watchdog releases the send gate regardless).
     */
    public void restorePending() {
        if (pendingTyped == null) return;
        String t = pendingTyped;
        Attachment a = pendingAttachment;
        pendingTyped = null;
        pendingAttachment = null;
        setText(t);
        if (a != null) setAttachment(a);
        updateChrome();
    }

    // ── mode popover ─────────────────────────────────────────────────────────

    private static final String[][] MODE_META = {
            {SessionMode.SEGURO.name(), Lang.t("Safe", "Seguro"),
                    Lang.t("Every destructive action asks for approval before it runs.",
                            "Toda ação destrutiva pede aprovação antes de executar.")},
            {SessionMode.OPERACIONAL.name(), Lang.t("Operational", "Operacional"),
                    Lang.t("Read-only actions run on their own; writes ask for approval.",
                            "Ações só de leitura executam sozinhas; escritas pedem aprovação.")},
            {SessionMode.TOTAL.name(), Lang.t("Full Access - #Pwn3dAll", "Acesso Total - #OwnaEles"),
                    Lang.t("Nothing asks for approval - the agent runs everything. Use it on your own target only.",
                            "Nada pede aprovação - o agente executa tudo. Use só em alvo próprio.")}
    };

    private JPopupMenu modePop;

    /** Keyboard walk over the open mode popover: the highlighted row index. */
    private int modeKeyRow = -1;
    /** The popover's rows, in display order (each carries its SessionMode under "agent.modeRow"). */
    private java.util.List<JComponent> modeRows = java.util.List.of();

    private int currentModeIndex() {
        for (int i = 0; i < modeRows.size(); i++) {
            if (modeRows.get(i).getClientProperty("agent.modeRow") == mode) return i;
        }
        return 0;
    }

    /** Keyboard walk on the open popover; a closed one opens first. */
    private void modeKeyMove(int delta) {
        if (!modeOpen) { toggleModePop(); return; }
        if (modeRows.isEmpty()) return;
        modeKeyRow = Math.max(0, Math.min(modeRows.size() - 1, modeKeyRow + delta));
        for (int i = 0; i < modeRows.size(); i++) {
            JComponent row = modeRows.get(i);
            Color base = (Color) row.getClientProperty("agent.rowBg");
            row.setBackground(i == modeKeyRow ? AgentTheme.RAISED : base);
        }
        modePop.repaint();
    }

    /** ENTER: pick the highlighted row, as its click does. */
    private void modeKeyPick() {
        if (!modeOpen || modeKeyRow < 0 || modeKeyRow >= modeRows.size()) return;
        Object m = modeRows.get(modeKeyRow).getClientProperty("agent.modeRow");
        if (!(m instanceof SessionMode picked)) return;
        closeModePop();
        pickMode(picked);
    }

    private void toggleModePop() {
        // Trust only a popup that is actually on screen: if a show() ever
        // failed, a stale open flag would swallow every later click.
        if (modePop != null && modePop.isVisible()) {
            closeModePop();
            return;
        }
        JPopupMenu pop = new JPopupMenu();
        pop.setBackground(AgentTheme.CARD); // the popup paints its own body too
        pop.setBorder(AgentTheme.popFrame());
        pop.setFocusable(false);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(AgentTheme.CARD);
        body.setOpaque(true);
        java.util.List<JComponent> rows = new java.util.ArrayList<>();
        for (String[] meta : MODE_META) {
            JComponent r = modeRow(pop, meta);
            rows.add(r);
            body.add(r);
        }
        pop.add(body);
        pop.pack();
        modePop = pop;
        modeRows = rows;
        // Keyboard starts on the current mode: DOWN/UP walk, ENTER picks, ESC closes.
        modeKeyRow = currentModeIndex();
        pop.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                modeOpen = false; modePop = null; modeKeyRow = -1;
                resetModeRows(body); // clear any hover the close left behind
            }
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                modeOpen = true;
            }
            @Override public void popupMenuCanceled(PopupMenuEvent e) {
                modeOpen = false; modePop = null; modeKeyRow = -1;
                resetModeRows(body);
            }
        });
        // Above the pill by default; below when that would leave the screen
        // top and below fits - staying above when neither side fits.
        int h = pop.getPreferredSize().height;
        int dy = -h - 6;
        if (pill.isShowing()) {
            Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            Point s = new Point(0, dy);
            SwingUtilities.convertPointToScreen(s, pill);
            if (s.y < screen.y) {
                Point b = new Point(0, pill.getHeight() + 6 + h);
                SwingUtilities.convertPointToScreen(b, pill);
                if (b.y <= screen.y + screen.height) dy = pill.getHeight() + 6;
            }
        }
        pop.show(pill, 0, dy);
    }

    /** Hovered popover rows keep their RAISED fill after a close - put the base colour back. */
    private void resetModeRows(JPanel body) {
        for (Component c : body.getComponents()) {
            if (c instanceof JComponent jc && jc.getClientProperty("agent.rowBg") instanceof Color base) {
                jc.setBackground(base);
                jc.repaint();
            }
        }
    }

    private void closeModePop() {
        modeOpen = false;
        if (modePop != null) modePop.setVisible(false);
        modePop = null;
    }

    private JComponent modeRow(JPopupMenu pop, String[] meta) {
        SessionMode m = SessionMode.valueOf(meta[0]);
        boolean current = m == mode;
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setBackground(current ? AgentTheme.RAISED : AgentTheme.CARD);
        row.setOpaque(true);
        row.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 10));
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        row.putClientProperty("agent.rowBg", current ? AgentTheme.RAISED : AgentTheme.CARD);
        row.putClientProperty("agent.modeRow", m);

        JLabel icon = new JLabel(AgentTheme.modeIcon(m, 15));
        icon.setVerticalAlignment(SwingConstants.TOP);
        row.add(icon, BorderLayout.WEST);

        JPanel texts = new JPanel();
        texts.setOpaque(false);
        texts.setLayout(new BoxLayout(texts, BoxLayout.Y_AXIS));
        JPanel labelLine = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        labelLine.setOpaque(false);
        JLabel label = new JLabel(meta[1]);
        label.setFont(AgentTheme.UI_BOLD);
        label.setForeground(AgentTheme.TEXT);
        labelLine.add(label);
        if (current) {
            JLabel ativo = new JLabel(Lang.t("active", "ativo"));
            ativo.setFont(AgentTheme.UI_SMALL);
            ativo.setForeground(AgentTheme.ACCENT);
            labelLine.add(ativo);
        }
        texts.add(labelLine);
        JLabel desc = new JLabel("<html><div style=\"width:236px;\">" + AgentTheme.esc(meta[2]) + "</div></html>");
        desc.setFont(AgentTheme.UI_SMALL);
        desc.setForeground(AgentTheme.MUTED);
        texts.add(desc);
        row.add(texts, BorderLayout.CENTER);

        row.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { if (m != mode) row.setBackground(AgentTheme.RAISED); }
            @Override public void mouseExited(MouseEvent e) { row.setBackground(m == mode ? AgentTheme.RAISED : AgentTheme.CARD); }
            @Override public void mouseClicked(MouseEvent e) {
                pop.setVisible(false);
                pickMode(m);
            }
        });
        return row;
    }

    private void pickMode(SessionMode m) {
        if (m == SessionMode.TOTAL) {
            askYolo(); // risk confirmation before turning approvals off
            return;
        }
        delegate.onModeChange(m);
    }

    /** The YoloDialog port - the skull confirm for Full Access - #Pwn3dAll. */
    private void askYolo() {
        Window w = SwingUtilities.getWindowAncestor(this);
        JDialog d = new JDialog(w, Lang.t("Enable Full Access - #Pwn3dAll mode?", "Ativar modo Acesso Total - #OwnaEles?"),
                Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JPanel body = new AgentTheme.Card(AgentTheme.CARD, AgentTheme.BORDER);
        body.setLayout(new BorderLayout(0, 8));
        body.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        head.setOpaque(false);
        head.add(new JLabel(AgentIcons.skull(26, AgentTheme.ERROR)));
        JLabel title = new JLabel(Lang.t("Enable Full Access - #Pwn3dAll mode?", "Ativar modo Acesso Total - #OwnaEles?"));
        title.setFont(AgentTheme.HEADING);
        title.setForeground(AgentTheme.TEXT);
        head.add(title);
        body.add(head, BorderLayout.NORTH);

        JPanel texts = new JPanel();
        texts.setOpaque(false);
        texts.setLayout(new BoxLayout(texts, BoxLayout.Y_AXIS));
        JLabel sub = new JLabel(Lang.t("No permission requests from here on.", "Sem pedidos de permissão daqui em diante."));
        sub.setFont(AgentTheme.UI);
        sub.setForeground(AgentTheme.MUTED);
        texts.add(sub);
        texts.add(Box.createVerticalStrut(10));
        for (String b : new String[]{
                Lang.t("\u2022 Running commands, writes to the target and replaying requests without confirmation.",
                        "\u2022 Execução de comandos, escritas no alvo e replay de requests sem confirmação."),
                Lang.t("\u2022 High-risk tools start running automatically.",
                        "\u2022 Ferramentas de alto risco passam a rodar automaticamente."),
                Lang.t("\u2022 Recommended only in a lab or on a target with explicit authorization.",
                        "\u2022 Recomendado apenas em laboratório ou alvo com autorização explícita.")}) {
            // HTML with a pinned width: the line wraps instead of clipping, and
            // pack() below lets the dialog grow with the content and the font.
            JLabel bl = AgentTheme.html("<div style='width:400px'>" + AgentTheme.esc(b) + "</div>");
            texts.add(bl);
            texts.add(Box.createVerticalStrut(3));
        }
        body.add(texts, BorderLayout.CENTER);

        JPanel foot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        foot.setOpaque(false);
        JButton cancel = AgentTheme.button(Lang.t("Cancel", "Cancelar"), null, AgentTheme.BtnStyle.GHOST);
        cancel.addActionListener(e -> d.dispose());
        JButton confirm = AgentTheme.button(Lang.t("Got it - enable Full Access - #Pwn3dAll",
                "Entendi - ativar Acesso Total - #OwnaEles"), AgentIcons.skull(14, AgentTheme.ERROR),
                AgentTheme.BtnStyle.DANGER);
        confirm.addActionListener(e -> {
            d.dispose();
            delegate.onModeChange(SessionMode.TOTAL);
        });
        foot.add(cancel);
        foot.add(confirm);
        body.add(foot, BorderLayout.SOUTH);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AgentTheme.BG);
        root.add(body, BorderLayout.CENTER);
        d.setContentPane(root);
        // The default is Cancel on purpose: a bare Enter must NOT switch
        // approvals off. Enabling Full Access is the deliberate path (Tab to
        // the danger button), and ESC just closes - neither one trusts.
        d.getRootPane().setDefaultButton(cancel);
        d.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.yolo.esc");
        d.getRootPane().getActionMap().put("agent.yolo.esc", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { d.dispose(); }
        });
        d.pack();
        d.setLocationRelativeTo(this);
        d.setVisible(true);
    }

    // ── hand-painted widgets ─────────────────────────────────────────────────

    /** The mode pill: tone-tinted button opening the popover. */
    private final class ModePill extends JButton {
    public static final long serialVersionUID = -7032877795240913107L;
        private Icon modeMark;   // cached - ImageIcons are rebuilt only on a mode change
        private Icon chevronMark;

        ModePill() {
            setFont(AgentTheme.UI);
            setFocusable(true); // Tab reaches the mode switch; DOWN/UP/ENTER/ESC drive the popover
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setText(" "); // everything is hand-drawn; no button chrome text
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(Lang.t("Operating mode", "Modo de operação"));
            addActionListener(e -> toggleModePop());
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_DOWN, 0), "agent.mode.down");
            getActionMap().put("agent.mode.down", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { modeKeyMove(1); }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_UP, 0), "agent.mode.up");
            getActionMap().put("agent.mode.up", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { modeKeyMove(-1); }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "agent.mode.enter");
            getActionMap().put("agent.mode.enter", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) {
                    if (modeOpen) modeKeyPick();
                    else toggleModePop();
                }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), "agent.mode.esc");
            getActionMap().put("agent.mode.esc", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) {
                    if (modeOpen) closeModePop();
                }
            });
            chevronMark = AgentIcons.chevronDown(11, AgentTheme.MUTED);
            modeMark = AgentTheme.modeIcon(mode, 14);
        }

        void modeChanged() {
            modeMark = AgentTheme.modeIcon(mode, 14); // drop the stale icons
            repaint();
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color t = AgentTheme.modeColor(mode);
            g2.setColor(barfsuite.ui.Theme.alpha(t, 0x1A));
            g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8));
            g2.setColor(barfsuite.ui.Theme.alpha(t, 0x4D));
            g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 8, 8));
            String label = mode.label();
            FontMetrics fm = g2.getFontMetrics(getFont());
            int iconX = 8;
            modeMark.paintIcon(this, g, iconX, (getHeight() - 14) / 2);
            int tx = iconX + 14 + 4;
            int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.setFont(getFont());
            g2.setColor(AgentTheme.TEXT);
            g2.drawString(label, tx, ty);
            chevronMark.paintIcon(this, g, tx + fm.stringWidth(label) + 4, (getHeight() - 11) / 2);
            g2.dispose();
            // No super.paintComponent: the pill is fully hand-drawn.
        }

        @Override public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            String label = mode.label();
            int w = 8 + 14 + 4 + fm.stringWidth(label) + 4 + 11 + 10;
            // Height follows the font so bigger system fonts never clip the label.
            return new Dimension(w, Math.max(24, fm.getHeight() + 10));
        }

        @Override public Dimension getMaximumSize() { return getPreferredSize(); } // hug - BoxLayout would stretch it
    }

    /** The send/steer button - big and legible: flat accent fill with icon and
     *  label ("Send"; "Steer" while a turn runs), no gradient, no glow. */
    private final class SendButton extends JButton {
    public static final long serialVersionUID = 6534936853142590806L;
        private boolean over;
        /** Cached (mode, enabled) icons - a fresh one per paint was pure churn. */
        private final java.util.Map<String, javax.swing.Icon> icons = new java.util.HashMap<>();

        SendButton() {
            setFont(AgentTheme.UI_BOLD);
            setFocusable(true); // Tab-reachable; Enter from the input already sends
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setForeground(AgentTheme.ON_ACCENT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(Lang.t("Send", "Enviar"));
            addActionListener(e -> submit());
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { over = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { over = false; repaint(); }
            });
            input.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                private void sync() { syncSendEnabled(); }
                @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { sync(); }
                @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { sync(); }
                @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { sync(); }
            });
        }

        void turnChanged() {
            setToolTipText(turnActive ? Lang.t("Steer - inject into the turn (\u21AA)", "Steer - injetar no turno (\u21AA)")
                    : Lang.t("Send", "Enviar"));
            revalidate();
            repaint();
        }

        private String label() {
            return turnActive ? Lang.t("Steer", "Injetar") : Lang.t("Send", "Enviar");
        }

        @Override public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            // icon 14 + gap 6 + text, breathing room 12/14 each side; never narrower than 96 px.
            // Height follows the font (ModePill's recipe) - 30 at the 13px reference.
            return new Dimension(Math.max(12 + 14 + 6 + fm.stringWidth(label()) + 14, 96),
                    Math.max(30, fm.getHeight() + 14));
        }

        @Override public Dimension getMaximumSize() { return getPreferredSize(); } // hug - BoxLayout would stretch it

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth() - 1, h = getHeight() - 1;
            boolean steer = turnActive;
            // Flat fill: accent idle, warn while steering - one colour each, hover brightens.
            Color fill = steer
                    ? (over ? AgentTheme.WARN.brighter() : AgentTheme.WARN)
                    : (over ? AgentTheme.ACCENT.brighter() : AgentTheme.ACCENT);
            if (isEnabled()) {
                g2.setColor(fill);
                g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, 8, 8));
                g2.setColor(steer ? AgentTheme.WARN.darker() : AgentTheme.ACCENT_DIM);
                g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, 8, 8));
            } else {
                g2.setColor(barfsuite.ui.Theme.alpha(fill, 0x59));
                g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, 8, 8));
            }
            Color fg = isEnabled()
                    ? AgentTheme.ON_ACCENT
                    : barfsuite.ui.Theme.alpha(AgentTheme.ON_ACCENT, 0x4D);
            FontMetrics fm = g2.getFontMetrics(getFont());
            String text = label();
            int textW = fm.stringWidth(text);
            int ix = (getWidth() - (14 + 6 + textW)) / 2;
            icon(steer, fg).paintIcon(this, g2, ix, (getHeight() - 14) / 2);
            g2.setFont(getFont());
            g2.setColor(fg);
            int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(text, ix + 14 + 6, ty);
            g2.dispose();
        }

        private javax.swing.Icon icon(boolean steer, Color fg) {
            // fg follows only isEnabled(), so four keys cover every state.
            String key = (steer ? "steer" : "send") + isEnabled();
            return icons.computeIfAbsent(key,
                    k -> steer ? AgentIcons.steer(14, fg) : AgentIcons.send(14, fg));
        }
    }
}
