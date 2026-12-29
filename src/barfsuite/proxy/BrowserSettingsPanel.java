package barfsuite.proxy;

import barfsuite.core.SuiteContext;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;

/** Settings for the bundled testing browser, shown under Settings > Browser. */
public class BrowserSettingsPanel extends OptionsPage {
    public static final long serialVersionUID = -2646566216944205792L;

    public BrowserSettingsPanel(SuiteContext ctx) {
        boolean relaxNow = ctx.settings().getBool(BrowserFlags.RELAX_KEY, true);
        JCheckBox relax = Ui.check("relax browser security while testing", "relaxar a segurança do navegador durante os testes", relaxNow);
        relax.addActionListener(e ->
                ctx.settings().setBool(BrowserFlags.RELAX_KEY, relax.isSelected()));
        JTextArea relaxNote = Ui.note(Lang.t(
            "Applies to the bundled browser and the crawler, which both run in an "
            + "isolated profile, separate from your regular browser profile. Allows cross-origin "
            + "reads, mixed content, private network requests and pop-ups, so that requests "
            + "the browser would otherwise block still reach the proxy and are "
            + "scanned. This increases coverage of the application. It does not change "
            + "scanner results for pages already seen, because every "
            + "passive check analyses the HTTP exchange at the proxy and does not rely on "
            + "browser enforcement. Takes effect the next time the browser is "
            + "launched.",
            "Aplica-se ao navegador embutido e ao crawler, que executam em um "
            + "perfil isolado, separado do perfil do seu navegador habitual. Permite leituras "
            + "entre origens, conteúdo misto, requisições a redes privadas e pop-ups, de modo que "
            + "requisições que o navegador bloquearia cheguem ao proxy e sejam "
            + "varridas. Isso aumenta a cobertura da aplicação. Não altera "
            + "os resultados do scanner para páginas já vistas, porque cada "
            + "verificação passiva analisa a troca HTTP no proxy e não depende da "
            + "aplicação das regras pelo navegador. Entra em vigor na próxima vez que o navegador for "
            + "iniciado."));
        section(Lang.t("Testing browser", "Navegador de teste"), relax, relaxNote);

        JTextArea where = Ui.note(Lang.t(
            "The browser is launched from the globe icon in the top bar or from Open browser on "
            + "the Proxy tab. It uses the bundled Chromium if present, otherwise a Chromium "
            + "installation found on the local host, with a dedicated profile under ~/.barfsuite/browser and the "
            + "proxy's CA certificate already trusted.",
            "O navegador é iniciado pelo ícone de globo na barra superior ou por Abrir navegador na "
            + "aba Proxy. Ele usa o Chromium embutido se presente, caso contrário uma instalação "
            + "do Chromium encontrada na máquina local, com um perfil dedicado em ~/.barfsuite/browser e o "
            + "certificado CA do proxy já confiável."));
        section(Lang.t("Launching", "Inicialização"), where);
    }
}
