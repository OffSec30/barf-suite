package barfsuite.ui;

import barfsuite.core.Debug;
import barfsuite.core.SuiteContext;

import javax.swing.*;
import java.awt.*;

/** Suite-wide communication and display options. */
public class SuiteOptionsPanel extends JPanel {
    public static final long serialVersionUID = 4050756549726074589L;

    public SuiteOptionsPanel(SuiteContext ctx) {
        super(new BorderLayout());
        OptionsPage page = new OptionsPage();

        JTextField connect = Ui.shortField(String.valueOf(ctx.settings().getInt("timeout.connect", 120)));
        JTextField read    = Ui.shortField(String.valueOf(ctx.settings().getInt("timeout.read", 120)));
        connect.addActionListener(e -> ctx.settings().setInt("timeout.connect", parse(connect, 120)));
        read.addActionListener(e -> ctx.settings().setInt("timeout.read", parse(read, 120)));
        page.section(Lang.t("timeouts (seconds)", "tempos limite (segundos)"),
                OptionsPage.fieldRow(Lang.t("connect", "conexão"), connect, ""),
                OptionsPage.fieldRow(Lang.t("read", "leitura"), read, ""));

        JCheckBox unpack = Ui.check("unpack gzip / deflate in responses",
                "descompactar gzip / deflate nas respostas",
                ctx.settings().getBool("http.unpackGzip", true));
        unpack.addActionListener(e -> ctx.settings().setBool("http.unpackGzip", unpack.isSelected()));
        JCheckBox allowRemote = Ui.check("allow the renderer to make HTTP requests (for images, etc.)",
                "permitir que o renderizador faça requisições HTTP (para imagens, etc.)",
                ctx.settings().getBool("render.allowHttp", false));
        allowRemote.addActionListener(e -> ctx.settings().setBool("render.allowHttp", allowRemote.isSelected()));
        page.section(Lang.t("HTTP", "HTTP"), unpack, allowRemote);

        // Display scale control.
        String[] scales = {"100%", "125%", "150%", "200%"};
        JComboBox<String> scaleCombo = Ui.combo(scales);
        int cur = (int) Math.round(UiScale.desired() * 100);
        scaleCombo.setSelectedItem(cur + "%");
        scaleCombo.addActionListener(e -> {
            String v = String.valueOf(scaleCombo.getSelectedItem()).replace("%", "");
            try {
                StateIO.saveBeforeRestart(ctx);
                UiScale.changeTo(Double.parseDouble(v) / 100.0, Main.launchArgs);
            }
            catch (Exception ex) { Debug.log("scale change: " + ex); }
        });
        JTextArea scaleNote = Ui.note(
            Lang.t("Scales the whole interface using real HiDPI rendering, so fonts, columns and "
            + "borders all grow together and stay crisp. Changing it restarts the app. Use "
            + "this if the app looks tiny on a high-density screen, or too large for a small "
            + "one. You can also launch with -Dbarfsuite.scale=2 (or 1.5, etc.).",
            "Ajusta a interface inteira com renderização HiDPI real, de modo que fontes, colunas e "
            + "bordas cresçam juntos e permaneçam nítidos. Mudar isso reinicia o aplicativo. Use "
            + "isso se o aplicativo parecer minúsculo em uma tela de alta densidade, ou grande demais "
            + "para uma tela pequena. Você também pode iniciar com -Dbarfsuite.scale=2 (ou 1.5, etc.)."));
        scaleNote.setPreferredSize(new java.awt.Dimension(600, 60));

        // Theme control: like scale, a change relaunches so the whole interface
        // (including the colours the Ui constants cache) comes up consistent.
        JComboBox<String> themeCombo = Ui.combo(new String[]{Lang.t("light", "claro"), Lang.t("dark", "escuro")});
        themeCombo.setSelectedIndex(Theme.darkPreferred() ? 1 : 0);
        themeCombo.addActionListener(e -> {
            boolean wantDark = themeCombo.getSelectedIndex() == 1;
            if (wantDark == Theme.dark) return;
            ctx.settings().set("ui.theme", wantDark ? "dark" : "light");
            StateIO.saveBeforeRestart(ctx);
            if (UiScale.relaunchWith(UiScale.desired(), Main.launchArgs)) System.exit(0);
        });
        JTextArea themeNote = Ui.note(Lang.t("Switches between the light and dark palette. "
                + "Changing it restarts the app so every panel comes up in the new theme.",
                "Alterna entre as paletas clara e escura. "
                + "Mudar isso reinicia o aplicativo para que cada painel apareça no novo tema."));
        themeNote.setMaximumSize(new java.awt.Dimension(600, themeNote.getPreferredSize().height));

        page.section(Lang.t("display", "exibição"),
                OptionsPage.labelRow(Lang.t("interface scale", "escala da interface"), scaleCombo),
                scaleNote,
                OptionsPage.labelRow(Lang.t("theme", "tema"), themeCombo),
                themeNote);

        JTextArea about = Ui.note(
            Lang.t("Barf Suite is an HTTP interception and testing suite.\n\n"
            + "To use the proxy: set your browser to use 127.0.0.1 port ",
            "Barf Suite é uma suíte de interceptação e teste de HTTP.\n\n"
            + "Para usar o proxy: configure seu navegador para usar 127.0.0.1 porta ")
            + barfsuite.proxy.ProxyListener.DEFAULT_PORT
            + Lang.t(" for HTTP and HTTPS, "
            + "then browse to http://barfsuite/ and install the certificate authority so that "
            + "TLS traffic can be inspected.",
            " para HTTP e HTTPS, "
            + "depois acesse http://barfsuite/ e instale a autoridade certificadora para que "
            + "o tráfego TLS possa ser inspecionado."));
        about.setPreferredSize(new Dimension(600, 90));
        page.section(Lang.t("about", "sobre"), about);

        add(page, BorderLayout.CENTER);
    }

    private static int parse(JTextField f, int def) {
        try { return Integer.parseInt(f.getText().trim()); } catch (Exception e) { return def; }
    }
}
