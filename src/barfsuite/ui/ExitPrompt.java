package barfsuite.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;

/**
 * The question asked before the application closes, drawn inside the main
 * window over a dimmed view of it.
 *
 * <p>It is not a window of its own, and that is the point. The close button
 * in a title bar belongs to the desktop, so to the application no click has
 * happened; a window it then opens is, to a desktop that guards against
 * windows pushing themselves forward, uninvited, and is kept underneath. The
 * main window then waits for an answer to a question nobody can see. A panel
 * inside the window cannot be put behind it.
 */
final class ExitPrompt extends JPanel {
    public static final long serialVersionUID = -8988845996133019717L;

    /**
     * What closing now would cost, as a sentence, or empty when nothing would
     * be lost and the application can simply close.
     */
    static String risk(boolean scanRunning, boolean unsavedData) {
        if (scanRunning && unsavedData) return Lang.t("A scan is running and this project is not saved to a file.",
                "Um scan está em execução e este projeto não está salvo em um arquivo.");
        if (scanRunning) return Lang.t("A scan is running and will be stopped.", "Um scan está em execução e será interrompido.");
        if (unsavedData) return Lang.t("This project is not saved to a file, so its contents will be lost.",
                "Este projeto não está salvo em um arquivo, então seu conteúdo será perdido.");
        return "";
    }

    private static final String KEY = "barfsuite.exitPrompt";
    private static final String RESIZE = "barfsuite.exitPrompt.resize";

    /** Ask in {@code frame} whether to exit. A second request while one is showing changes nothing. */
    static void ask(JFrame frame, String risk, Runnable onExit) {
        JLayeredPane layers = frame.getLayeredPane();
        if (layers.getClientProperty(KEY) != null) return;
        ExitPrompt p = new ExitPrompt(risk);
        layers.putClientProperty(KEY, p);
        Runnable close = () -> {
            layers.remove(p);
            layers.putClientProperty(KEY, null);
            layers.revalidate();
            layers.repaint();
        };
        p.cancel.addActionListener(e -> close.run());
        p.exit.addActionListener(e -> { close.run(); onExit.run(); });
        p.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
        p.getActionMap().put("close", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { close.run(); }
        });
        p.setBounds(0, 0, layers.getWidth(), layers.getHeight());
        layers.add(p, JLayeredPane.MODAL_LAYER);
        // The panel covers the window whatever size it is taken to while the
        // question stands. One resize listener is installed for the frame's
        // life and follows whatever prompt (if any) is showing - asking again
        // must not stack a fresh listener each time.
        if (layers.getClientProperty(RESIZE) == null) {
            java.awt.event.ComponentAdapter follow = new java.awt.event.ComponentAdapter() {
                @Override public void componentResized(java.awt.event.ComponentEvent e) {
                    if (layers.getClientProperty(KEY) instanceof ExitPrompt q)
                        q.setBounds(0, 0, layers.getWidth(), layers.getHeight());
                }
            };
            layers.putClientProperty(RESIZE, follow);
            layers.addComponentListener(follow);
        }
        layers.revalidate();
        layers.repaint();
        p.cancel.requestFocusInWindow();
    }

    private final JButton cancel = Ui.button("Cancel", "Cancelar", "Keep Barf Suite open", "mantém o Barf Suite aberto");
    private final JButton exit = Ui.button("Exit", "Sair", "Close Barf Suite", "fecha o Barf Suite");

    private ExitPrompt(String risk) {
        super(new GridBagLayout());
        setOpaque(false);
        // Nothing underneath takes a click or the pointer while the question stands.
        addMouseListener(new MouseAdapter() { });
        addMouseMotionListener(new MouseAdapter() { });
        addMouseWheelListener(e -> { });
        setFocusCycleRoot(true);

        JLabel title = Ui.label(Lang.t("Exit Barf Suite?", "Sair do Barf Suite?"));
        title.setFont(Ui.BOLD.deriveFont(Ui.BOLD.getSize2D() + 2f));
        JLabel what = Ui.label("<html><div style='width:" + Ui.em(300) + "px'>" + risk + "</div></html>");
        Theme.primary(exit);
        Ui.sameSize(cancel, exit);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(exit);

        JPanel card = new JPanel(new BorderLayout(0, Ui.em(10)));
        card.setBackground(Theme.BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER), Ui.pad(18, 20, 14, 20)));
        JPanel text = new JPanel(new BorderLayout(0, Ui.em(8)));
        text.setOpaque(false);
        text.add(title, BorderLayout.NORTH);
        text.add(what, BorderLayout.CENTER);
        card.add(text, BorderLayout.CENTER);
        card.add(buttons, BorderLayout.SOUTH);
        add(card);
    }

    @Override protected void paintComponent(Graphics g) {
        g.setColor(Theme.alpha(Color.BLACK, 110));   // the scrim over the frame behind the prompt
        g.fillRect(0, 0, getWidth(), getHeight());
    }
}
