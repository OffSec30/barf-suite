package barfsuite.ui;

import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import java.awt.*;

/**
 * The about box: the logo, the build, what it runs on, and where the project
 * lives. Links open in the desktop browser.
 */
public final class AboutDialog {

    private AboutDialog() {}

    /** Where the about box's links lead. */
    public static final String REPO = Unbuilt.PROJECT_URL;
    public static final String SITE = "https://OffSec30.github.io/barf-suite";
    public static final String BLOG = "https://www.offsecblog.com/";

    public static void show(Component parent) {
        JPanel panel = new JPanel(new BorderLayout(18, 0));
        panel.setOpaque(false);
        panel.setBorder(Ui.pad(6, 6, 6, 10));

        JLabel logo = new JLabel(AppIcon.icon(96));
        logo.setVerticalAlignment(SwingConstants.TOP);
        panel.add(logo, BorderLayout.WEST);

        JEditorPane text = new JEditorPane("text/html", html());
        text.setEditable(false);
        text.setOpaque(false);
        text.setFont(Ui.PLAIN);
        text.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        text.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) open(e.getURL().toString());
        });
        panel.add(text, BorderLayout.CENTER);

        JOptionPane.showMessageDialog(parent, panel, Lang.t("About Barf Suite", "Sobre o Barf Suite"), JOptionPane.PLAIN_MESSAGE);
    }

    static String html() {
        String accent = String.format("#%06x", Theme.ACCENT.getRGB() & 0xFFFFFF);
        String muted = String.format("#%06x", Theme.MUTED.getRGB() & 0xFFFFFF);
        StringBuilder sb = new StringBuilder();
        sb.append("<html><body style='font-family:Dialog;font-size:12pt;width:380px'>");
        sb.append("<div style='font-size:16pt;font-weight:bold'>Barf Suite</div>");
        sb.append("<p>").append(Lang.t("A web security testing suite built around an intercepting proxy.",
                "Uma suíte de teste de segurança web construída em torno de um proxy interceptador.")).append("</p>");
        sb.append("<table cellpadding='1' cellspacing='0'>");
        row(sb, Lang.t("Build", "Build"), Main.VERSION);
        row(sb, Lang.t("Scan engine", "Motor de scan"), engineVersion());
        row(sb, "Java", System.getProperty("java.vendor") + " " + System.getProperty("java.version"));
        row(sb, Lang.t("System", "Sistema"), System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")");
        row(sb, Lang.t("Licence", "Licença"), "GNU AGPL v3.0");
        sb.append("</table>");
        sb.append("<p>");
        link(sb, accent, REPO, Lang.t("Source and issues on GitHub", "Código-fonte e issues no GitHub"));
        link(sb, accent, REPO + "/releases/latest", Lang.t("Latest release", "Última versão"));
        link(sb, accent, SITE, Lang.t("Project site", "Site do projeto"));
        link(sb, accent, REPO + "/blob/main/CONTRIBUTING.md", Lang.t("How to contribute", "Como contribuir"));
        link(sb, accent, BLOG, Lang.t("Blog: OffSec Blog", "Blog: OffSec Blog"));
        sb.append("</p>");
        sb.append("<div style='color:").append(muted).append("'>").append(Lang.t(
                "Built by its community. Every contribution is credited.",
                "Construído pela sua comunidade. Toda contribuição é creditada.")).append("</div>");
        sb.append("</body></html>");
        return sb.toString();
    }

    private static void row(StringBuilder sb, String k, String v) {
        sb.append("<tr><td style='padding-right:14px'><b>").append(k).append("</b></td><td>")
          .append(v == null ? "-" : v).append("</td></tr>");
    }

    private static void link(StringBuilder sb, String colour, String url, String label) {
        sb.append("<a href='").append(url).append("' style='color:").append(colour)
          .append("'>").append(label).append("</a><br>");
    }

    private static String engineVersion() {
        try { return barfsuite.engine.ZapEngine.describe(); }
        catch (Exception e) { return "OWASP ZAP"; }
    }

    /**
     * Open a URL in the desktop browser; true when something took it. The
     * caller decides what a failure means - for a PoC file, the manual-open
     * alert with the path.
     */
    public static boolean open(String url) {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (os.contains("linux")) {
            return openVia("xdg-open", url) || openVia("gio", "open", url) || openVia("x-www-browser", url);
        }
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(java.net.URI.create(url));
                return true;
            }
        } catch (Exception ignored) {}
        return openVia("open", url);
    }

    private static boolean openVia(String... cmd) {
        try {
            new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
