package barfsuite.ui;

import barfsuite.core.ProjectOptions;
import barfsuite.core.SuiteContext;

import javax.swing.*;
import java.awt.*;

/**
 * The strip above the site map and the proxy history that says the proxy is no
 * longer recording out-of-scope traffic, with a button to turn it back on. It
 * shows itself whenever the setting goes off and can be closed until the next
 * time; closing it does not change the setting.
 */
public final class OutOfScopeBanner extends JPanel {
    public static final long serialVersionUID = -405525296957968859L;

    private boolean dismissed;

    public OutOfScopeBanner(SuiteContext ctx) {
        super(new BorderLayout());
        // A pale band set in from the edges, as in the reference: the strip itself is clear and
        // the band is drawn inside it.
        setOpaque(false);
        setBorder(Ui.pad(5, 10, 0, 10));
        JPanel band = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(Theme.BANNER_WASH);
                g.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        band.setOpaque(false);
        band.setBorder(Ui.pad(1, 10, 1, 8));
        super.add(band, BorderLayout.CENTER);

        JLabel text = Ui.label(Lang.t("Logging of out-of-scope Proxy traffic is disabled",
                "O registro de tráfego do Proxy fora do escopo está desativado"));
        text.setIcon(ToolIcons.info());
        text.setIconTextGap(8);
        JButton reenable = Ui.button("Re-enable", "Reativar", "Resume logging of out-of-scope traffic",
                "retoma o registro de tráfego fora do escopo");
        reenable.addActionListener(e -> ctx.settings().setBool(ProjectOptions.LOG_OUT_OF_SCOPE, true));
        JPanel middle = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        middle.setOpaque(false);
        middle.add(text);
        middle.add(reenable);
        band.add(middle, BorderLayout.CENTER);

        JButton close = new JButton(Glyphs.cross(14, Theme.TEXT));
        close.setMargin(new Insets(2, 4, 2, 4));
        close.setBorderPainted(false);
        close.setContentAreaFilled(false);
        close.setFocusable(false);
        close.setToolTipText(Lang.t("hide this message", "ocultar esta mensagem"));
        close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        close.addActionListener(e -> { dismissed = true; refresh(ctx); });
        band.add(close, BorderLayout.EAST);

        ctx.settings().addListener(key -> {
            if (ProjectOptions.LOG_OUT_OF_SCOPE.equals(key)) {
                if (ProjectOptions.logOutOfScope(ctx.settings())) dismissed = false;
                SwingUtilities.invokeLater(() -> refresh(ctx));
            }
        });
        ctx.addScopeListener(() -> SwingUtilities.invokeLater(() -> refresh(ctx)));
        refresh(ctx);
    }

    /** Shown only while there is a scope for the setting to apply to. */
    private void refresh(SuiteContext ctx) {
        setVisible(!dismissed && !ctx.scope().isEmpty() && !ProjectOptions.logOutOfScope(ctx.settings()));
        revalidate();
        repaint();
    }
}
