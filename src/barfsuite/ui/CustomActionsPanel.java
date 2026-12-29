package barfsuite.ui;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The "Custom actions" side panel of a message editor: scripts that act on
 * the shown request or response. Empty until some exist, with Add samples,
 * Load and New; populated, a list of the actions with Run beside each.
 * Actions are scripts of the custom-action function in the script library
 * (Extensions > Script library), so one place manages them.
 */
public final class CustomActionsPanel extends JPanel {
    public static final long serialVersionUID = 3708423034295128384L;

    private static Path dir() { return Path.of(System.getProperty("user.home", "."), ".barfsuite", "scripts", "custom-action"); }

    private final CardLayout cards = new CardLayout();
    private final DefaultListModel<String> model = new DefaultListModel<>();

    public CustomActionsPanel() {
        setLayout(cards);
        setOpaque(false);

        JButton samples = Ui.primaryButton("Add samples", "Adicionar exemplos", "Add sample custom actions to the library",
                "adiciona ações personalizadas de exemplo à biblioteca");
        samples.addActionListener(e -> { addSamples(); reload(); });
        JButton load = Ui.button("Load", "Carregar", "Select a script from the library", "seleciona um script da biblioteca");
        load.setIcon(Glyphs.arrow(14, Theme.ICON, 1));
        load.addActionListener(e -> load());
        JButton neu = Ui.button("New", "Novo", "Create a custom action", "cria uma ação personalizada");
        neu.setIcon(Glyphs.plus(14, Theme.ICON));
        neu.addActionListener(e -> goToLibrary());
        JLabel learn = new JLabel("<html><u>" + Lang.t("Learn more", "Saiba mais") + "</u></html>");
        learn.setFont(Ui.PLAIN);
        learn.setForeground(Theme.ACCENT);
        learn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        learn.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { Unbuilt.openProject(CustomActionsPanel.this); }
        });
        // The pane's empty state, drawn like every other empty pane in the
        // suite: the panel's own mark, the invitation, the three ways in and
        // the way to the docs beneath them.
        JPanel empty = EmptyState.withFooter(EmptyState.of(Glyphs.bolt(64, Theme.ACCENT), 12,
                Lang.t("No custom actions", "Nenhuma ação personalizada"),
                Lang.t("Try our sample scripts to see how they work. You can also load scripts from your library or create your own.",
                        "Experimente nossos scripts de exemplo para ver como funcionam. Você também pode carregar scripts da sua biblioteca ou criar os seus."),
                240, Theme.BG, samples, load, neu), learn, 12);
        add(empty, "empty");

        JList<String> list = new JList<>(model);
        list.setFont(Ui.PLAIN);
        list.setFixedCellHeight(26);
        JButton run = Ui.primaryButton("Run", "Executar", "run the selected action on this message", "executa a ação selecionada nesta mensagem");
        run.addActionListener(e -> {
            String n = list.getSelectedValue();
            // Nothing runs a saved action yet, so it does not say that one ran.
            if (n != null) Unbuilt.MSG_CUSTOMACTION.showDialog(this);
        });
        JButton edit = Ui.button(Lang.t("Edit", "Editar"));
        edit.addActionListener(e -> goToLibrary());
        JButton more = Ui.button(Lang.t("Load", "Carregar"));
        more.addActionListener(e -> load());
        JPanel full = new JPanel(new BorderLayout(0, 6));
        full.setOpaque(false);
        full.setBorder(Ui.pad(8, 8, 8, 8));
        full.add(Ui.scroll(list), BorderLayout.CENTER);
        full.add(Ui.row(run, edit, more), BorderLayout.SOUTH);
        add(full, "list");
        reload();
    }

    private void reload() {
        model.clear();
        if (Files.isDirectory(dir())) {
            try (var ds = Files.newDirectoryStream(dir(), "*.java")) {
                for (Path p : ds) model.addElement(p.getFileName().toString().replaceAll("\\.java$", ""));
            } catch (java.io.IOException ignore) { }
        }
        cards.show(this, model.isEmpty() ? "empty" : "list");
    }

    private void addSamples() {
        try {
            Files.createDirectories(dir());
            write("Add a header", "// void action(HttpRequestResponse requestResponse, Utilities utilities)\n"
                    + "requestResponse.request().withAddedHeader(\"X-Custom\", \"1\");\n");
            write("Copy response body", "// void action(HttpRequestResponse requestResponse, Utilities utilities)\n"
                    + "utilities.clipboard(requestResponse.response().body());\n");
            write("Log status code", "// void action(HttpRequestResponse requestResponse, Utilities utilities)\n"
                    + "utilities.log(\"Status: \" + requestResponse.response().statusCode());\n");
        } catch (java.io.IOException e) {
            JOptionPane.showMessageDialog(this, Ui.failure("Could not write the samples", "Não foi possível gravar os exemplos", e), Lang.t("Add samples", "Adicionar exemplos"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void write(String name, String body) throws java.io.IOException {
        Path f = dir().resolve(name + ".java");
        if (!Files.exists(f)) Files.writeString(f, body);
    }

    private void load() {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Files.createDirectories(dir());
            Path src = fc.getSelectedFile().toPath();
            String base = src.getFileName().toString().replaceAll("\\.[^.]+$", "");
            Files.copy(src, dir().resolve(base + ".java"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            JOptionPane.showMessageDialog(this, Ui.failure("Could not load", "Não foi possível carregar", e), Lang.t("Load", "Carregar"), JOptionPane.ERROR_MESSAGE);
        }
        reload();
    }

    private void goToLibrary() {
        for (Frame f : Frame.getFrames()) if (f instanceof SuiteFrame sf) { sf.selectTool("extensions"); break; }
    }
}
