package barfsuite.extensions;

import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.File;

/**
 * The "Load extension" dialog: extension type and file. Returns null when
 * cancelled.
 */
public final class LoadExtensionDialog {

    private LoadExtensionDialog() {}

    public record Result(String type, File file) {}

    public static Result show(Component parent) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog d = new JDialog(owner, Lang.t("Load extension", "Carregar extensão"), Dialog.ModalityType.APPLICATION_MODAL);
        final Result[] out = {null};

        JRadioButton java = Ui.radio("Java", true);
        JRadioButton python = Ui.radio("Python", false);
        JRadioButton ruby = Ui.radio("Ruby", false);
        ButtonGroup types = new ButtonGroup();
        types.add(java); types.add(python); types.add(ruby);

        JTextField file = Ui.field("");
        JButton pick = Ui.button(Lang.t("Select file...", "Escolher arquivo..."));
        pick.addActionListener(e -> {
            JFileChooser fc = new barfsuite.ui.FileChooser(file.getText().isBlank() ? System.getProperty("user.home") : file.getText());
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION) file.setText(fc.getSelectedFile().getAbsolutePath());
        });

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(Ui.pad(16, 20, 10, 20));
        body.add(left(Ui.heading("Extension details", "Detalhes da extensão")));
        body.add(left(Ui.row(Ui.label(Lang.t("Extension type:", "Tipo da extensão:")), java, python, ruby)));
        body.add(left(Ui.row(Ui.label(Lang.t("Extension file (.jar, .py, .rb):", "Arquivo da extensão (.jar, .py, .rb):")), file, pick)));

        JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        JButton next = Ui.primaryButton("Next", "Avançar", "Load the extension", "Carrega a extensão");
        cancel.addActionListener(e -> d.dispose());
        next.addActionListener(e -> {
            if (file.getText().isBlank()) {
                JOptionPane.showMessageDialog(d, Lang.t("Choose the extension file.", "Escolha o arquivo da extensão."),
                        Lang.t("Load extension", "Carregar extensão"), JOptionPane.WARNING_MESSAGE);
                return;
            }
            String type = python.isSelected() ? "Python" : ruby.isSelected() ? "Ruby" : "Java";
            out[0] = new Result(type, new File(file.getText().strip()));
            d.dispose();
        });
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        bar.add(cancel);
        bar.add(next);

        JPanel root = new JPanel(new BorderLayout());
        root.add(body, BorderLayout.CENTER);
        root.add(bar, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.pack();
        d.setMinimumSize(d.getSize());
        d.setLocationRelativeTo(parent);
        d.getRootPane().setDefaultButton(next);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(),
                javax.swing.KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setVisible(true);
        return out[0];
    }

    private static JComponent left(JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (c instanceof JTextArea) Ui.sizeNote((JTextArea) c, 520);
        return c;
    }
}
