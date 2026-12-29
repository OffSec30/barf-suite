package barfsuite.websocket;

import barfsuite.core.*;
import barfsuite.proxy.WebSocketConnection;
import barfsuite.proxy.WsInterceptor;
import barfsuite.ui.*;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;

/**
 * WebSocket traffic, shown as a sub-tab of the Proxy tool:
 * a history of every frame relayed, a viewer, a replay box to inject frames into
 * a live connection, and a frame interceptor that pauses text/binary frames so
 * they can be edited or dropped in flight.
 */
public class WebSocketsPanel extends JPanel implements WsInterceptor {
    public static final long serialVersionUID = -8196010997047172257L;

    private final SuiteContext ctx;
    private final HistoryModel model = new HistoryModel();
    private JTable table;
    private JTextArea viewer;

    private JComboBox<WebSocketConnection> connCombo;
    private JTextField sendField;

    private JCheckBox interceptToggle;
    private JTextArea editArea;
    private CardLayout editCards;
    private JPanel editStack;
    private JButton forward, drop;
    private JLabel heldLabel, droppedLabel;
    private final Object gate = new Object();
    private final ArrayDeque<Held> heldQueue = new ArrayDeque<>();
    private Held shown;
    private long droppedCount;

    public WebSocketsPanel(SuiteContext ctx) {
        super(new BorderLayout());
        this.ctx = ctx;
        ctx.wsStore().addListener(new WebSocketStore.Listener() {
            @Override public void messageAdded(WebSocketMessage m) {
                SwingUtilities.invokeLater(() -> model.add(m));
            }
            @Override public void messageRemoved(WebSocketMessage m) {
                SwingUtilities.invokeLater(() -> model.remove(m));
            }
            @Override public void reloaded(List<WebSocketMessage> all) {
                SwingUtilities.invokeLater(() -> model.reload(all));
            }
        });
        WebSocketConnection.setInterceptor(this);
        WebSocketConnection.addLiveListener(() -> SwingUtilities.invokeLater(this::refreshConnections));

        JTabbedPane inner = new JTabbedPane();
        inner.setFont(Ui.PLAIN);
        inner.addTab(Lang.t("History", "Histórico"), buildHistory());
        inner.addTab(Lang.t("Intercept", "Interceptação"), buildIntercept());

        // Until a frame has been seen the page says so, as the reference does.
        JButton open = Ui.primaryButton("Open browser", "Abrir navegador",
                "Launch a browser routed through the proxy", "Inicia um navegador roteado pelo proxy");
        open.addActionListener(e -> {
            for (Frame f : Frame.getFrames()) if (f instanceof SuiteFrame sf) { sf.launchBrowserPublic(); break; }
        });
        CardLayout cards = new CardLayout();
        JPanel body = new JPanel(cards);
        body.add(EmptyState.of(EmptyState.art(0.77), 33, Lang.t("WebSockets history is empty", "O histórico de WebSockets está vazio"),
                Lang.t("This displays the history of all WebSocket traffic sent between Barf Suite's browser and your target "
                + "applications. WebSockets provide long-lived connections for streaming data and other asynchronous traffic.",
                       "Isto exibe o histórico de todo o tráfego WebSocket enviado entre o navegador do Barf Suite e as suas aplicações "
                + "alvo. WebSockets fornecem conexões de longa duração para dados em streaming e outro tráfego assíncrono."),
                325, Theme.BG, EmptyState.learnMore(), open), "empty");
        body.add(inner, "content");
        Runnable sync = () -> cards.show(body, model.getRowCount() == 0 && !WebSocketConnection.intercepting ? "empty" : "content");
        model.addTableModelListener(e -> sync.run());
        sync.run();
        add(body, BorderLayout.CENTER);
    }

    // ---------------- history + replay ----------------

    private JComponent buildHistory() {
        table = new JTable(model);
        Ui.styleTable(table);
        Ui.newestFirst(table, 0);
        Ui.distributeWidths(table, 50, 60, 70, 70, 70, 360);
        barfsuite.ui.RowSelection.watch(table, model::at, this::showSelected);

        viewer = new JTextArea();
        viewer.setFont(Ui.MONO);
        viewer.setEditable(false);

        JButton clear = Ui.button(Lang.t("Clear", "limpar"));
        clear.addActionListener(e -> { ctx.wsStore().clear(); model.clear(); });

        connCombo = Ui.combo(new WebSocketConnection[0]);
        sendField = Ui.field("");
        JButton send = Ui.primaryButton("send frame", "enviar frame",
                "Inject a text frame into the selected live connection", "Injeta um frame de texto na conexão ao vivo selecionada");
        send.addActionListener(e -> replay());
        refreshConnections();

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        bar.add(clear);
        bar.add(new JSeparator(SwingConstants.VERTICAL));
        bar.add(Ui.bold(Lang.t("replay:", "replay:")));
        bar.add(Ui.label(Lang.t("connection", "conexão")));
        bar.add(connCombo);
        bar.add(sendField);
        bar.add(send);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, Ui.scroll(table), Ui.scroll(viewer));
        split.setDividerSize(1);
        Ui.balance(split, 0.6);

        JPanel root = new JPanel(new BorderLayout());
        root.add(bar, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        return root;
    }

    private void showSelected() {
        int r = table.getSelectedRow();
        if (r < 0) { viewer.setText(""); return; }
        WebSocketMessage m = model.at(table.convertRowIndexToModel(r));
        viewer.setText(m == null ? "" : m.text());
        viewer.setCaretPosition(0);
    }

    private void refreshConnections() {
        if (connCombo == null) return;
        Object selected = connCombo.getSelectedItem();
        connCombo.removeAllItems();
        for (WebSocketConnection c : WebSocketConnection.live()) connCombo.addItem(c);
        if (selected != null) connCombo.setSelectedItem(selected);
    }

    private void replay() {
        WebSocketConnection c = (WebSocketConnection) connCombo.getSelectedItem();
        String text = sendField.getText();
        if (c == null) { ctx.alert("websockets", "no live connection selected"); return; }
        Thread t = new Thread(() -> {
            try { c.sendTextToServer(text); }
            catch (Exception ex) { ctx.alert("websockets", "send failed: " + ex.getMessage()); }
        }, "ws-replay");
        t.setDaemon(true);
        t.start();
    }

    // ---------------- interception ----------------

    private JComponent buildIntercept() {
        interceptToggle = Ui.check("intercept WebSocket frames", "interceptar frames WebSocket", false);
        interceptToggle.addActionListener(e -> {
            WebSocketConnection.intercepting = interceptToggle.isSelected();
            // Switching interception off releases everything held at once, as
            // the HTTP intercept's release all does: no relay thread is left
            // parked on a frame nobody will decide.
            if (!interceptToggle.isSelected()) releaseAll();
        });
        heldLabel = Ui.label(Lang.t("no frame held", "nenhum frame retido"));
        droppedLabel = Ui.label("");
        editArea = new JTextArea();
        editArea.setFont(Ui.MONO);
        editArea.setEditable(false);
        forward = Ui.primaryButton("forward", "encaminhar",
                "Forward this frame, including any edits", "Encaminha este frame, incluindo quaisquer edições");
        drop = Ui.button("drop", "descartar", "Discard this frame", "Descarta este frame");
        forward.setEnabled(false);
        drop.setEnabled(false);
        forward.addActionListener(e -> resolveForward());
        drop.addActionListener(e -> resolveDrop());

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        top.add(interceptToggle);
        top.add(new JSeparator(SwingConstants.VERTICAL));
        top.add(forward);
        top.add(drop);
        top.add(heldLabel);
        top.add(droppedLabel);

        JPanel root = new JPanel(new BorderLayout());
        root.add(top, BorderLayout.NORTH);
        // A light note where the held frame would be, so the empty editor is
        // not a bare grey field.
        editCards = new CardLayout();
        editStack = new JPanel(editCards);
        editStack.add(EmptyState.of(EmptyState.art(0.6), 22, Lang.t("No frame is held", "Nenhum frame retido"),
                Lang.t("Turn interception on and the next frame that passes is held here to inspect, edit, forward or drop.",
                       "Ative a interceptação e o próximo frame que passar será retido aqui para inspecionar, editar, encaminhar ou descartar."),
                280, Theme.BG), "empty");
        editStack.add(Ui.scroll(editArea), "held");
        root.add(editStack, BorderLayout.CENTER);
        root.add(Ui.note(Lang.t(" Text frames can be edited before forwarding; binary frames are forwarded as captured.",
                                 " Frames de texto podem ser editados antes do encaminhamento; frames binários são encaminhados como capturados.")),
                BorderLayout.SOUTH);
        return root;
    }

    /**
     * One held frame and its decision. The relay thread parks on the latch and
     * the UI only counts it down, which never blocks - the SynchronousQueue
     * hand-off this replaces could stall the EDT whenever the relay thread was
     * not already parked in take(), and a resolve had to be pushed to a
     * background thread to be safe.
     */
    private static final class Held {
        final WebSocketMessage frame;
        private final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        private final java.util.concurrent.atomic.AtomicBoolean decided = new java.util.concurrent.atomic.AtomicBoolean();
        private volatile WsInterceptor.Decision decision = WsInterceptor.Decision.forward();

        Held(WebSocketMessage frame) { this.frame = frame; }

        void resolve(WsInterceptor.Decision d) {
            if (decided.compareAndSet(false, true)) { decision = d; latch.countDown(); }
        }

        WsInterceptor.Decision await() {
            try { latch.await(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); resolve(WsInterceptor.Decision.forward()); }
            return decision;
        }
    }

    /**
     * Called on a relay thread for each frame the interception rules stall.
     * One frame is on the stage at a time (its relay thread parks here until
     * the tester decides it) and the following frames wait in a bounded queue,
     * so a chatty socket cannot park an unbounded share of the proxy's
     * connection threads: past the cap the newest frames are discarded, and
     * the tab counts every one of them.
     */
    @Override public WsInterceptor.Decision intercept(WebSocketMessage f) {
        Held h = new Held(f);
        boolean queued;
        synchronized (gate) {
            // The relay checked the toggle a moment ago; interception may have
            // been switched off since, and a frame held now would sit here with
            // nobody to decide it.
            if (!WebSocketConnection.intercepting) return WsInterceptor.Decision.forward();
            queued = heldQueue.size() < HELD_CAP;
            if (queued) { heldQueue.add(h); presentNext(); }
        }
        if (!queued) {
            long n;
            synchronized (gate) { n = ++droppedCount; }
            SwingUtilities.invokeLater(() -> droppedLabel.setText(
                    Lang.t("dropped, queue full: ", "descartados, fila cheia: ") + n));
            return WsInterceptor.Decision.drop();
        }
        return h.await();
    }

    /** The cap on frames waiting their turn on the stage. */
    private static final int HELD_CAP = 500;

    /** Put the next queued frame on the stage, if the stage is free. Returns whether one was presented. Call with the gate held. */
    private boolean presentNext() {
        if (shown != null) return false;
        Held next = heldQueue.poll();
        if (next == null) return false;
        shown = next;
        WebSocketMessage f = next.frame;
        SwingUtilities.invokeLater(() -> showHeld(f));
        return true;
    }

    /**
     * Hand the decision over and free the stage for the next held frame. One
     * decision per frame: a second click, or a release that races the first,
     * changes nothing. Neither this nor the latch's countdown ever blocks the
     * event thread.
     */
    private void resolve(Held h, WsInterceptor.Decision d) {
        boolean wasShown;
        boolean presented;
        synchronized (gate) {
            h.resolve(d);
            wasShown = shown == h;
            if (wasShown) shown = null;
            // invokeLater is FIFO: when presentNext has already queued the next
            // frame's showHeld, a clearHeld queued after it would run later and
            // leave that frame on the stage with dead buttons, its relay parked
            // on a latch nobody counts down. The clear only runs when the stage
            // was not handed straight on.
            presented = presentNext();
        }
        if (wasShown && !presented) SwingUtilities.invokeLater(this::clearHeld);
    }

    /** Release every held frame unchanged. Used when interception is switched off. */
    private void releaseAll() {
        List<Held> all = new ArrayList<>();
        synchronized (gate) {
            if (shown != null) { all.add(shown); shown = null; }
            all.addAll(heldQueue);
            heldQueue.clear();
            droppedCount = 0;
        }
        for (Held h : all) h.resolve(WsInterceptor.Decision.forward());
        if (all.isEmpty()) return;
        SwingUtilities.invokeLater(() -> {
            droppedLabel.setText("");
            clearHeld();
        });
    }

    private void showHeld(WebSocketMessage f) {
        heldLabel.setText("#" + f.connectionId + "  " + f.direction + "  " + f.op + "  " + f.length() + Lang.t(" bytes", " bytes"));
        editCards.show(editStack, "held");
        boolean textFrame = f.op == WebSocketMessage.Op.TEXT;
        editArea.setText(f.text());
        editArea.setEditable(textFrame);
        editArea.setCaretPosition(0);
        forward.setEnabled(true);
        drop.setEnabled(true);
    }

    private void clearHeld() {
        heldLabel.setText(Lang.t("no frame held", "nenhum frame retido"));
        editCards.show(editStack, "empty");
        editArea.setText("");
        editArea.setEditable(false);
        forward.setEnabled(false);
        drop.setEnabled(false);
    }

    private void resolveForward() {
        Held h;
        synchronized (gate) { h = shown; }
        if (h == null) return;
        if (h.frame.op == WebSocketMessage.Op.TEXT) {
            resolve(h, WsInterceptor.Decision.edit(editArea.getText().getBytes(StandardCharsets.UTF_8)));
        } else {
            resolve(h, WsInterceptor.Decision.forward());
        }
    }

    private void resolveDrop() {
        Held h;
        synchronized (gate) { h = shown; }
        if (h != null) resolve(h, WsInterceptor.Decision.drop());
    }

    private final class HistoryModel extends AbstractTableModel {
    public static final long serialVersionUID = 4970540634026381958L;
        private final String[] cols = {"#", Lang.t("Conn", "Conn"), Lang.t("Direction", "Direção"), Lang.t("Opcode", "Opcode"),
                Lang.t("Length", "Comprimento"), Lang.t("Preview", "Prévia")};
        private final List<WebSocketMessage> rows = new ArrayList<>();
        void add(WebSocketMessage m) { rows.add(m); fireTableRowsInserted(rows.size() - 1, rows.size() - 1); }
        /** A frame dropped by the memory cap leaves the table. */
        void remove(WebSocketMessage m) { if (rows.remove(m)) fireTableDataChanged(); }
        /**
         * A restored project replaces the history wholesale: rebuild once from
         * the given frames. Only the light index comes across; payloads reload
         * from disk per selection, so a large restore never pulls every frame's
         * bytes at once.
         */
        void reload(List<WebSocketMessage> all) { rows.clear(); rows.addAll(all); fireTableDataChanged(); }
        void clear() { rows.clear(); fireTableDataChanged(); }
        WebSocketMessage at(int r) { return r >= 0 && r < rows.size() ? rows.get(r) : null; }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return (c == 0 || c == 4) ? Integer.class : String.class; }
        @Override public Object getValueAt(int r, int c) {
            WebSocketMessage m = rows.get(r);
            return switch (c) {
                case 0 -> r + 1;
                case 1 -> "#" + m.connectionId;
                case 2 -> m.direction == WebSocketMessage.Direction.C2S ? Lang.t("client->server", "cliente->servidor") : Lang.t("server->client", "servidor->cliente");
                case 3 -> m.op + (m.edited ? Lang.t(" (edited)", " (editado)") : "");
                case 4 -> m.length();
                default -> m.preview();
            };
        }
    }
}
