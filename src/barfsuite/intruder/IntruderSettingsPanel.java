package barfsuite.intruder;

import barfsuite.core.Settings;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Sections;
import barfsuite.ui.Ui;
import barfsuite.ui.settings.SettingsPage;

import javax.swing.*;
import java.awt.*;

/**
 * Settings &gt; Tools &gt; Intruder: how the tool itself behaves. The values of
 * one attack stay on that attack's own Settings pane.
 */
public class IntruderSettingsPanel extends SettingsPage {
    public static final long serialVersionUID = -8704846652394325700L;

    public static final String THREADS_KEY   = "intruder.threads";
    public static final String THROTTLE_KEY  = "intruder.throttleMs";
    public static final String REDIRECTS_KEY = "intruder.followRedirects";

    /** Where the side panel stands: {@code right} or {@code left}. */
    public static final String SIDE_POSITION = "intruder.side.position";
    /** How the side panel opens: {@code auto} or {@code collapsed}. */
    public static final String SIDE_MODE = "intruder.side.mode";
    /** What Auto does to a parameter's value: {@code replace} or {@code append}. */
    public static final String AUTO_PLACE = "intruder.autoPlace";
    /** What a new tab starts with: {@code default}, {@code first} or {@code last}. */
    public static final String NEW_TAB = "intruder.newTab";
    /** Closing a running attack: {@code background}, {@code delete} or {@code ask}. */
    public static final String CLOSE_RUNNING = "intruder.close.running";
    /** Closing a finished attack: {@code save}, {@code memory}, {@code delete} or {@code ask}. */
    public static final String CLOSE_FINISHED = "intruder.close.finished";
    /** Where the predefined payload lists come from: {@code builtin} or {@code custom}. */
    public static final String LISTS = "intruder.lists";
    public static final String LISTS_DIR = "intruder.lists.dir";

    public IntruderSettingsPanel(Settings s) {
        // ---- side panel layout: two captioned groups parted by a rule ----
        JRadioButton[] position = radios(s, SIDE_POSITION, "right", new String[] { "left", "right" }, barfsuite.ui.Lang.t("Left", "Esquerda"), barfsuite.ui.Lang.t("Right", "Direita"));
        JRadioButton[] mode = radios(s, SIDE_MODE, "auto", new String[] { "auto", "collapsed" },
                barfsuite.ui.Lang.t("Auto-expanded when there is enough space", "Expandido automaticamente quando há espaço suficiente"), barfsuite.ui.Lang.t("Always collapsed", "Sempre recolhido"));
        JPanel layout = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        layout.setOpaque(false);
        layout.add(radioGroup(barfsuite.ui.Lang.t("Position", "Posição"), 15, position));
        layout.add(groupRule());
        layout.add(radioGroup(barfsuite.ui.Lang.t("Display mode", "Modo de exibição"), 12, mode));
        block(barfsuite.ui.Lang.t("Default Intruder side panel layout", "Layout padrão do painel lateral do Intruder"), Kind.USER,
                barfsuite.ui.Lang.t("Use these settings to choose the default layout of the Intruder side panel.",
                   "Use estas configurações para escolher o layout padrão do painel lateral do Intruder."),
                () -> { s.remove(SIDE_POSITION); s.remove(SIDE_MODE); reselect(position, 1); reselect(mode, 0); },
                layout);

        JRadioButton[] place = radios(s, AUTO_PLACE, "replace", new String[] { "replace", "append" },
                barfsuite.ui.Lang.t("Replace base parameter value", "Substituir o valor do parâmetro base"), barfsuite.ui.Lang.t("Append to base parameter value", "Anexar ao valor do parâmetro base"));
        restoreMark().block(barfsuite.ui.Lang.t("Automatic payload placement", "Posicionamento automático de payloads"), Kind.USER,
                barfsuite.ui.Lang.t("Use these settings to control whether any automatically-placed payload positions will replace or append to the existing parameter values.",
                   "Use estas configurações para controlar se as posições de payload colocadas automaticamente substituirão ou anexarão aos valores existentes dos parâmetros."),
                () -> { s.remove(AUTO_PLACE); reselect(place, 0); },
                place[0], place[1]);

        JRadioButton[] tab = radios(s, NEW_TAB, "default", new String[] { "default", "first", "last" },
                barfsuite.ui.Lang.t("Use default attack configuration", "Usar a configuração de ataque padrão"), barfsuite.ui.Lang.t("Copy configuration from first tab", "Copiar a configuração da primeira aba"), barfsuite.ui.Lang.t("Copy configuration from last tab", "Copiar a configuração da última aba"));
        restoreMark().block(barfsuite.ui.Lang.t("New tab configuration", "Configuração de nova aba"), Kind.USER,
                barfsuite.ui.Lang.t("Use these settings to control which tab configuration Intruder uses when new tabs are opened.",
                   "Use estas configurações para controlar qual configuração de aba o Intruder usa quando novas abas são abertas."),
                () -> { s.remove(NEW_TAB); reselect(tab, 0); },
                tab[0], tab[1], tab[2]);

        JRadioButton[] running = radios(s, CLOSE_RUNNING, "ask", new String[] { "background", "delete", "ask" },
                barfsuite.ui.Lang.t("Continue my attack in the background", "Continuar meu ataque em segundo plano"), barfsuite.ui.Lang.t("Delete my attack", "Excluir meu ataque"), barfsuite.ui.Lang.t("Ask me what to do each time", "Perguntar o que fazer a cada vez"));
        JRadioButton[] finished = radios(s, CLOSE_FINISHED, "ask", new String[] { "save", "memory", "delete", "ask" },
                barfsuite.ui.Lang.t("Save my attack to the project file", "Salvar meu ataque no arquivo do projeto"), barfsuite.ui.Lang.t("Keep in memory", "Manter em memória"), barfsuite.ui.Lang.t("Delete my attack", "Excluir meu ataque"), barfsuite.ui.Lang.t("Ask me what to do each time", "Perguntar o que fazer a cada vez"));
        restoreMark().block(barfsuite.ui.Lang.t("Behaviour when closing result windows", "Comportamento ao fechar janelas de resultados"), Kind.USER,
                barfsuite.ui.Lang.t("Use these settings to control Intruder's behaviour when closing result windows.",
                   "Use estas configurações para controlar o comportamento do Intruder ao fechar janelas de resultados."),
                () -> { s.remove(CLOSE_RUNNING); s.remove(CLOSE_FINISHED); reselect(running, 2); reselect(finished, 3); },
                Sections.gap(5), Sections.caption(barfsuite.ui.Lang.t("When closing attacks that are in progress:", "Ao fechar ataques em andamento:")), Sections.gap(5),
                wide(running[0]), wide(running[1]), wide(running[2]),
                Sections.gap(15), Sections.caption(barfsuite.ui.Lang.t("When closing finished attacks:", "Ao fechar ataques concluídos:")), Sections.gap(5),
                wide(finished[0]), wide(finished[1]), wide(finished[2]), wide(finished[3]));

        JRadioButton[] lists = radios(s, LISTS, "builtin", new String[] { "builtin", "custom" },
                barfsuite.ui.Lang.t("Use the built-in payload lists", "Usar as listas de payloads integradas"), barfsuite.ui.Lang.t("Load payload lists from a custom directory", "Carregar listas de payloads de um diretório personalizado"));
        JPanel dir = pathRow(s, LISTS_DIR, "", true, barfsuite.ui.Lang.t("Select directory...", "Selecionar diretório..."));
        block(barfsuite.ui.Lang.t("Predefined payload lists", "Listas de payloads predefinidas"), Kind.USER,
                barfsuite.ui.Lang.t("Use these settings to select the source of Intruder's predefined payload lists. Each text file in a custom directory is offered as a list, one payload per line.",
                   "Use estas configurações para selecionar a origem das listas de payloads predefinidas do Intruder. Cada arquivo de texto em um diretório personalizado é oferecido como uma lista, um payload por linha."),
                () -> { s.remove(LISTS); s.remove(LISTS_DIR); reselect(lists, 0); },
                lists[0], lists[1], OptionsPage.indent(dir, 22));
    }

    /** A radio whose text stands a little further from its mark, as the reference sets these lists. */
    private static JRadioButton wide(JRadioButton r) {
        r.setIconTextGap(r.getIconTextGap() + 6);
        return r;
    }

    /** Put a restored group back on its default without storing anything. */
    private static void reselect(JRadioButton[] radios, int index) {
        if (!radios[index].isSelected()) radios[index].setSelected(true);
    }
}
