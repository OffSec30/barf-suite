package barfsuite.dashboard;

import barfsuite.engine.ScanAuth;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;

/**
 * Where a session check is made. The user selects a request, the request is
 * sent with the scan's session and without it, and both requests and their
 * real responses are shown: the requests, so it can be seen which cookie,
 * token or other header carries the session; the responses, so the user can
 * highlight text that is there only while logged in. Highlighting it puts it
 * in the Logged-in text box; Verify proves it; OK adds the check. The text is then
 * proven on the application before the check can be added: it must be in
 * every response with the session and absent without it.
 *
 * <p>Nothing here decides what a logged-in response looks like. The user says
 * so, by the text, and the application confirms it.
 */
final class SessionCheckDialog {
    private SessionCheckDialog() {}

    /** The most of a response that is put on screen. The whole of it is searched whatever is shown. */
    static final int SHOWN = 400_000;
    /** The colour of a test that failed: the theme's own error red, as a test that passed is in its green. */
    private static final Color FAILED = Theme.ERROR;
    /** The width of the window's contents, in the units of {@link Ui#em}. */
    private static final int WIDE = 860;

    /**
     * @param candidates the requests to choose from
     * @param session    the session's headers, as the scan will send them
     * @param extra      the headers typed in by hand, sent as well
     * @return the proven check to add, or null when the window was closed without one
     */
    static ScanAuth.Check show(Component parent, List<ScanAuth.Check> candidates, List<ScanAuth.Header> session, List<ScanAuth.Header> extra) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), Lang.t("Session check", "Verificação de sessão"),
                java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        List<ScanAuth.Header> all = new ArrayList<>(extra);
        all.addAll(session);

        List<String> names = new ArrayList<>();
        for (ScanAuth.Check c : candidates) names.add(c.request.method() + "  " + c.service.url() + c.request.requestTarget());
        DefaultListModel<String> listed = new DefaultListModel<>();
        List<Integer> listedIndex = new ArrayList<>();
        JList<String> list = new JList<>(listed);
        list.setFont(Ui.PLAIN);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setVisibleRowCount(6);
        JTextField search = new JTextField();
        search.setFont(Ui.PLAIN);
        search.setToolTipText(Lang.t("Show only requests whose URL contains this text. Multiple words must all match",
                "Mostra apenas requisições cuja URL contém este texto. Várias palavras devem todas corresponder"));
        JLabel count = Ui.label(" ");
        count.setForeground(Theme.MUTED);

        JTextArea with = area(), without = area(), withSent = area(), withoutSent = area();
        JTabbedPane answers = new JTabbedPane();
        answers.setFont(Ui.PLAIN);
        answers.addTab(Lang.t("With the session", "Com a sessão"), pair(withSent, with));
        answers.addTab(Lang.t("Without the session", "Sem a sessão"), pair(withoutSent, without));

        JTextField text = Ui.field("", 34);
        JButton verify = Ui.button(Lang.t("Verify", "Verificar"),
                Lang.t("Send the request " + ScanAuth.TIMES + " times with the session and once without it, and check for the text each time",
                        "Envia a requisição " + ScanAuth.TIMES + " vezes com a sessão e uma sem ela, e procura o texto a cada vez"));
        JButton clear = Ui.button(Lang.t("Clear", "Limpar"),
                Lang.t("Remove the logged-in text and its result, to highlight other text",
                        "Remove o texto de logado e o resultado dele, para destacar outro texto"));
        JLabel result = Ui.label(Lang.t("Select a request.", "Selecione uma requisição."));
        result.setForeground(Theme.TEXT);
        JButton add = Ui.button("OK", "OK",
                "Add this request and its logged-in text as a session check. Available once the text has been verified",
                "Adiciona esta requisição e o texto de logado dela como verificação de sessão. Disponível após o texto ser verificado");
        JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        // What the result line says, and how: plainly, or as a test that passed or failed.
        java.util.function.BiConsumer<String, Color> say = (words, colour) -> {
            result.setText(words);
            result.setToolTipText(words);
            result.setForeground(colour);
        };
        add.setEnabled(false);

        // What is on screen now, and what was last proven: Add is offered only for a proven pair of request and text.
        ScanAuth.Check[] current = {null}, proven = {null};
        int[] turn = {0};
        ScanAuth.Check[] chosen = {null};

        Runnable unproven = () -> { proven[0] = null; add.setEnabled(false); };

        Runnable fill = () -> {
            listed.clear();
            listedIndex.clear();
            List<String> match = ApplicationLoginPanel.matching(names, search.getText());
            java.util.Set<String> want = new java.util.HashSet<>(match);
            for (int i = 0; i < names.size(); i++) if (want.contains(names.get(i))) { listed.addElement(names.get(i)); listedIndex.add(i); }
            count.setText(Lang.t(listed.size() + " of " + names.size() + " shown",
                    listed.size() + " de " + names.size() + " exibidas"));
        };

        Runnable send = () -> {
            int row = list.getSelectedIndex();
            if (row < 0 || row >= listedIndex.size()) return;
            ScanAuth.Check from = candidates.get(listedIndex.get(row));
            ScanAuth.Check c = new ScanAuth.Check(from.service, from.request);
            current[0] = c;
            unproven.run();
            int mine = ++turn[0];
            for (JTextArea t : new JTextArea[] {with, without, withSent, withoutSent}) t.setText("");
            answers.setSelectedIndex(0);
            say.accept(Lang.t("Sending the request with the session and without it...",
                    "Enviando a requisição com a sessão e sem ela..."), Theme.TEXT);
            new Thread(() -> {
                ScanAuth.Answer a = ScanAuth.ask(c, all, true), b = ScanAuth.ask(c, all, false);
                SwingUtilities.invokeLater(() -> {
                    if (mine != turn[0]) return;
                    show(withSent, a.sent());
                    show(withoutSent, b.sent());
                    if (a.ok()) show(with, a.shown());
                    if (b.ok()) show(without, b.shown());
                    if (!a.ok()) { say.accept(Lang.t("No response with the session (", "Sem resposta com a sessão (")
                            + a.error() + Lang.t(").", ")."), Theme.TEXT); return; }
                    String said = Lang.t("Returned ", "Retornou ") + a.status()
                            + Lang.t(" with the session and ", " com a sessão e ")
                            + (b.ok() ? String.valueOf(b.status()) : Lang.t("no response", "sem resposta"))
                            + Lang.t(" without it. Highlight text in the response that shows you are logged in.",
                            " sem ela. Destaque o texto na resposta que mostra que você está logado.");
                    say.accept(said, Theme.TEXT);
                });
            }, "session-check-send").start();
        };

        Runnable prove = () -> {
            ScanAuth.Check c = current[0];
            if (c == null) { say.accept(Lang.t("Select a request first.", "Selecione uma requisição primeiro."), Theme.TEXT); return; }
            String wanted = text.getText();
            if (wanted.isBlank()) { say.accept(Lang.t("Highlight the logged-in text in the response with the session first.",
                    "Destaque primeiro o texto de logado na resposta com a sessão."), Theme.TEXT); return; }
            c.text = wanted;
            unproven.run();
            int mine = ++turn[0];
            say.accept(Lang.t("Verifying...", "Verificando..."), Theme.TEXT);
            verify.setEnabled(false);   // Clear stays: it calls a check off
            new Thread(() -> {
                ScanAuth.Proof p;
                try { p = ScanAuth.measure(c, session, extra); }
                catch (RuntimeException ex) { p = new ScanAuth.Proof(false, false,
                        Lang.t("Could not be verified: ", "Não foi possível verificar: ") + ex, null, null); }
                final ScanAuth.Proof got = p;
                SwingUtilities.invokeLater(() -> {
                    verify.setEnabled(true);
                    if (mine != turn[0]) return;
                    say.accept(got.said(), got.ok() ? Theme.OK : FAILED);
                    if (got.with() != null) { show(withSent, got.with().sent()); if (got.with().ok()) show(with, got.with().shown()); }
                    if (got.without() != null) { show(withoutSent, got.without().sent()); if (got.without().ok()) show(without, got.without().shown()); }
                    // A refusal is explained by the response that caused it: bring that one to the front.
                    if (got.misleading()) answers.setSelectedIndex(1);
                    if (got.ok() && wanted.equals(text.getText())) { proven[0] = c; add.setEnabled(true); }
                });
            }, "session-check-prove").start();
        };

        list.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) send.run(); });
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { fill.run(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { fill.run(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { fill.run(); }
        });
        search.addActionListener(e -> { if (!listed.isEmpty()) { list.setSelectedIndex(0); list.requestFocusInWindow(); } });
        // Text changed after a test: the result on show no longer speaks for what is in the box.
        Runnable edited = () -> {
            unproven.run();
            if (result.getForeground() != Theme.TEXT) say.accept(Lang.t("The text has changed. Press Verify.",
                    "O texto mudou. Pressione Verificar."), Theme.TEXT);
        };
        text.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { edited.run(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { edited.run(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { edited.run(); }
        });
        clear.addActionListener(e -> {
            ++turn[0];                      // a check still running is no longer waited for
            text.setText("");
            unproven.run();
            say.accept(current[0] == null ? Lang.t("Select a request.", "Selecione uma requisição.")
                    : Lang.t("Highlight text in the response that shows you are logged in.",
                            "Destaque o texto na resposta que mostra que você está logado."), Theme.TEXT);
            text.requestFocusInWindow();
        });
        text.addActionListener(e -> prove.run());
        verify.addActionListener(e -> prove.run());
        // Text highlighted in the response with the session goes straight into the box: by the mouse when it
        // is let go, or by the keys. Verifying is left to the button, so nothing is sent while the user is still choosing.
        Runnable picked = () -> {
            String chosenText = with.getSelectedText();
            if (chosenText == null || chosenText.isBlank() || chosenText.equals(text.getText())) return;
            text.setText(chosenText);
            say.accept(Lang.t("Press Verify to check this text.", "Pressione Verificar para conferir este texto."), Theme.TEXT);
        };
        with.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { picked.run(); }
        });
        with.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override public void keyReleased(java.awt.event.KeyEvent e) { picked.run(); }
        });
        add.addActionListener(e -> { chosen[0] = proven[0]; dialog.dispose(); });
        cancel.addActionListener(e -> dialog.dispose());

        fill.run();
        JPanel find = new JPanel(new BorderLayout(8, 0));
        find.setOpaque(false);
        find.add(Ui.label(Lang.t("Search:", "Pesquisa:")), BorderLayout.WEST);
        find.add(search, BorderLayout.CENTER);
        find.add(count, BorderLayout.EAST);
        JScrollPane listScroll = Ui.scroll(list);
        listScroll.setPreferredSize(new Dimension(Ui.em(WIDE), Ui.em(104)));
        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        JTextArea note = Ui.note(Lang.t("Select a request whose response shows that you are logged in, such as an account page or an API call that returns your details. "
                + "It is sent with the scan's session and without it, and both requests and responses are shown below. Highlight text that appears "
                + "only while logged in, then press Verify: the session is treated as valid for as long as the response contains that text.",
                "Selecione uma requisição cuja resposta mostra que você está logado, como uma página de conta ou uma chamada de API que retorna seus detalhes. "
                + "Ela é enviada com a sessão do scan e sem ela, e ambas as requisições e respostas são mostradas abaixo. Destaque o texto que aparece "
                + "apenas quando está logado e pressione Verificar: a sessão é tratada como válida enquanto a resposta contiver esse texto."));
        Ui.sizeNote(note, Ui.em(WIDE));
        top.add(note, BorderLayout.NORTH);
        top.add(find, BorderLayout.CENTER);
        top.add(listScroll, BorderLayout.SOUTH);

        answers.setPreferredSize(new Dimension(Ui.em(WIDE), Ui.em(290)));

        // Three rows: the text, what was found of it, and the buttons together, all the same size.
        JButton[] four = {verify, clear, cancel, add};
        int bw = 0, bh = 0;
        for (JButton b : four) { bw = Math.max(bw, b.getPreferredSize().width); bh = Math.max(bh, b.getPreferredSize().height); }
        bw = Math.max(bw, Ui.em(84));
        for (JButton b : four) { b.setPreferredSize(new Dimension(bw, bh)); b.setMinimumSize(new Dimension(bw, bh)); }
        JPanel textRow = new JPanel(new BorderLayout(8, 0));
        textRow.setOpaque(false);
        textRow.add(Ui.label(Lang.t("Logged-in text:", "Texto de logado:")), BorderLayout.WEST);
        textRow.add(text, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new BorderLayout(8, 0));
        buttons.setOpaque(false);
        buttons.add(Ui.row(verify, clear), BorderLayout.WEST);
        buttons.add(Ui.row(cancel, add), BorderLayout.EAST);
        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        bottom.setOpaque(false);
        bottom.add(textRow, BorderLayout.NORTH);
        bottom.add(result, BorderLayout.CENTER);
        bottom.add(buttons, BorderLayout.SOUTH);

        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBorder(Ui.pad(12, 12, 12, 12));
        p.add(top, BorderLayout.NORTH);
        p.add(answers, BorderLayout.CENTER);
        p.add(bottom, BorderLayout.SOUTH);
        dialog.setContentPane(p);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(SwingUtilities.getWindowAncestor(parent));
        SwingUtilities.invokeLater(search::requestFocusInWindow);
        dialog.setVisible(true);
        return chosen[0];
    }

    /** A request and its response side by side, each under its name. */
    private static JComponent pair(JTextArea request, JTextArea response) {
        javax.swing.JSplitPane split = new javax.swing.JSplitPane(javax.swing.JSplitPane.HORIZONTAL_SPLIT,
                titled(Lang.t("Request", "Requisição"), request), titled(Lang.t("Response", "Resposta"), response));
        split.setBorder(null);
        split.setDividerSize(6);
        // Placed by proportion each time the pane is given its size. Left to itself the divider of a tab
        // first drawn after its text had loaded was placed from that text, and squeezed the request.
        Ui.balance(split, 0.42);
        return split;
    }

    private static JComponent titled(String title, JTextArea area) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setOpaque(false);
        p.setBorder(Ui.pad(6, 0, 0, 0));
        p.add(Ui.bold(title), BorderLayout.NORTH);
        p.add(Ui.scroll(area), BorderLayout.CENTER);
        p.setMinimumSize(new Dimension(Ui.em(120), 0));
        return p;
    }

    private static JTextArea area() {
        JTextArea a = new JTextArea();
        a.setEditable(false);
        a.setFont(Ui.MONO);
        a.setLineWrap(true);
        a.setWrapStyleWord(false);
        return a;
    }

    /** Put a response on screen from its start. A very long one is cut for display only. */
    private static void show(JTextArea area, String shown) {
        area.setText(shown.length() > SHOWN
                ? shown.substring(0, SHOWN) + "\n\n" + Lang.t("[The rest of this response is not displayed. All of it is searched for the text.]",
                        "[O restante desta resposta não é exibido. Tudo dela é procurado pelo texto.]") : shown);
        area.setCaretPosition(0);
    }
}
