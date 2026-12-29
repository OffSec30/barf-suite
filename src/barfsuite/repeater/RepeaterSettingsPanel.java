package barfsuite.repeater;

import barfsuite.core.Settings;
import barfsuite.ui.Lang;
import barfsuite.ui.Sections;
import barfsuite.ui.settings.SettingsPage;

import javax.swing.*;

/**
 * Settings &gt; Tools &gt; Repeater: the defaults every Repeater tab sends with.
 * A tab's own settings menu can override them for that tab.
 */
public class RepeaterSettingsPanel extends SettingsPage {
    public static final long serialVersionUID = -1720138953419564722L;

    public static final String H1_REUSE = "repeater.h1Reuse";
    public static final String H2_REUSE = "repeater.h2Reuse";
    public static final String ALPN_OVERRIDE = "repeater.alpnOverride";
    public static final String UPDATE_LENGTH = "repeater.updateContentLength";
    public static final String UNPACK = "repeater.unpack";
    public static final String NORMALISE = "repeater.normaliseLineEndings";
    public static final String STRIP_CONNECTION = "repeater.stripConnection";
    /** {@code never}, {@code onsite}, {@code inscope} or {@code always}. */
    public static final String FOLLOW = "repeater.follow";
    public static final String REDIRECT_COOKIES = "repeater.redirectCookies";
    public static final String REDIRECT_PROTOCOL = "repeater.redirectProtocol";
    /** Seconds a streaming response is read for; 0 never gives up. */
    public static final String STREAM_TIMEOUT = "repeater.streamTimeout";

    public static final String[] FOLLOW_VALUES = { "never", "onsite", "inscope", "always" };
    public static final String[] FOLLOW_LABELS = { Lang.t("Never", "Nunca"), Lang.t("On-site only", "Somente no próprio site"), Lang.t("In-scope only", "Somente no escopo"), Lang.t("Always", "Sempre") };

    /** Each setting's default, as the string the store would hold. */
    public static String defaultOf(String key) {
        switch (key) {
            case H1_REUSE: case ALPN_OVERRIDE: case REDIRECT_COOKIES: case REDIRECT_PROTOCOL: return "false";
            case FOLLOW: return "never";
            case STREAM_TIMEOUT: return "600";
            default: return "true";
        }
    }

    public RepeaterSettingsPanel(Settings s) {
        JCheckBox h1 = check(s, H1_REUSE, false, Lang.t("HTTP/1 connection reuse", "Reutilização de conexão HTTP/1"));
        JCheckBox h2 = check(s, H2_REUSE, true, Lang.t("HTTP/2 connection reuse", "Reutilização de conexão HTTP/2"));
        JCheckBox alpn = check(s, ALPN_OVERRIDE, false, Lang.t("Allow HTTP/2 ALPN override", "Permitir sobrescrever o ALPN do HTTP/2"));
        block(Lang.t("Connections", "Conexões"), Kind.PROJECT,
                Lang.t("Use these settings to control how Repeater handles connection reuse, and whether it can send HTTP/2 requests even when the server doesn't advertise HTTP/2 support via ALPN.",
                       "Use estas configurações para controlar como o Repeater lida com a reutilização de conexões e se ele pode enviar solicitações HTTP/2 mesmo quando o servidor não anuncia suporte a HTTP/2 via ALPN."),
                () -> { s.remove(H1_REUSE); s.remove(H2_REUSE); s.remove(ALPN_OVERRIDE);
                        h1.setSelected(false); h2.setSelected(true); alpn.setSelected(false); },
                h1, h2, alpn);

        JCheckBox length = check(s, UPDATE_LENGTH, true, Lang.t("Update content length", "Atualizar tamanho do conteúdo"));
        JCheckBox unpack = check(s, UNPACK, true, Lang.t("Unpack compressed responses", "Descompactar respostas comprimidas"));
        JCheckBox normalise = check(s, NORMALISE, true, Lang.t("Normalize HTTP/1 line endings", "Normalizar finais de linha do HTTP/1"));
        JCheckBox strip = check(s, STRIP_CONNECTION, true, Lang.t("Strip Connection header over HTTP/2", "Remover o header Connection sobre HTTP/2"));
        block(Lang.t("Message modification", "Modificação de mensagens"), Kind.PROJECT,
                Lang.t("Use these settings to tweak aspects of Repeater's behaviour when sending or receiving messages.",
                       "Use estas configurações para ajustar aspectos do comportamento do Repeater ao enviar ou receber mensagens."),
                () -> { for (String k : new String[] { UPDATE_LENGTH, UNPACK, NORMALISE, STRIP_CONNECTION }) s.remove(k);
                        for (JCheckBox b : new JCheckBox[] { length, unpack, normalise, strip }) b.setSelected(true); },
                length, unpack, normalise, strip);

        JRadioButton[] follow = radios(s, FOLLOW, "never", FOLLOW_VALUES, FOLLOW_LABELS);
        JCheckBox cookies = check(s, REDIRECT_COOKIES, false, Lang.t("Process cookies in redirects", "Processar cookies em redirecionamentos"));
        JCheckBox protocol = check(s, REDIRECT_PROTOCOL, false, Lang.t("Use selected protocol for cross-domain redirects", "Usar o protocolo selecionado em redirecionamentos entre domínios"));
        JLabel heading = Sections.caption(Lang.t("Follow redirects", "Seguir redirecionamentos"));
        int g = barfsuite.ui.Ui.fontGrowth();
        heading.setBorder(barfsuite.ui.Ui.pad(2, 0, g > 0 ? 1 : 0, 0));
        heading.setPreferredSize(new java.awt.Dimension(heading.getPreferredSize().width, 15 + g));
        block(Lang.t("Redirects", "Redirecionamentos"), Kind.PROJECT,
                Lang.t("Use these settings to control how Repeater should handle redirection responses.",
                       "Use estas configurações para controlar como o Repeater deve tratar respostas de redirecionamento."),
                () -> { s.remove(FOLLOW); s.remove(REDIRECT_COOKIES); s.remove(REDIRECT_PROTOCOL);
                        follow[0].setSelected(true); cookies.setSelected(false); protocol.setSelected(false); },
                heading, Sections.gap(6),
                follow[0], follow[1], follow[2], follow[3],
                Sections.gap(5), cookies, protocol);

        JTextField timeout = number(s, STREAM_TIMEOUT, 600, 6);
        if (barfsuite.ui.Ui.fontGrowth() > 0) {   // 80px wide at the usual 13px, as measured
            timeout.setColumns(0);
            timeout.setPreferredSize(new java.awt.Dimension(80, timeout.getPreferredSize().height));
        }
        block(Lang.t("Streaming responses", "Respostas em streaming"), Kind.PROJECT,
                Lang.t("Use this setting to control how long Repeater keeps a streaming connection open. To turn off the timeout, set it to 0.",
                       "Use esta configuração para controlar por quanto tempo o Repeater mantém uma conexão de streaming aberta. Para desativar o tempo limite, defina-a como 0."),
                () -> { s.remove(STREAM_TIMEOUT); timeout.setText("600"); },
                labelled(Lang.t("Streaming response timeout (seconds):", "Tempo limite da resposta em streaming (segundos):"), timeout));
    }
}
