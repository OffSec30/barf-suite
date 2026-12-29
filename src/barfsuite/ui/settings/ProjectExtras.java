package barfsuite.ui.settings;

import barfsuite.core.ProjectOptions;
import barfsuite.core.Settings;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Sections;

import javax.swing.*;
import java.awt.*;

/**
 * one more block at the foot of the page whose subject it shares: what the
 * history records under Scope, what the project file keeps under Logging, and
 * how much traffic is held in memory under Performance.
 */
final class ProjectExtras {

    private ProjectExtras() { }

    /** Project > Scope: whether out-of-scope traffic is recorded at all. */
    static void history(SettingsPage p, SuiteContext ctx) {
        Settings s = ctx.settings();
        String[] choices = {barfsuite.ui.Lang.t("Ask each time", "Perguntar cada vez"),
                barfsuite.ui.Lang.t("Stop logging out-of-scope traffic", "Parar de registrar tráfego fora do escopo"),
                barfsuite.ui.Lang.t("Keep logging all traffic", "Continuar registrando todo o tráfego")};
        String[] keys = {"ask", "stop", "keep"};
        JComboBox<String> onScope = barfsuite.ui.Ui.combo(choices);
        Runnable show = () -> {
            String current = ProjectOptions.outOfScopeChoice(s);
            for (int i = 0; i < keys.length; i++) if (keys[i].equals(current)) onScope.setSelectedIndex(i);
        };
        show.run();
        onScope.addActionListener(e -> s.set(ProjectOptions.OUT_OF_SCOPE_CHOICE, keys[onScope.getSelectedIndex()]));
        p.block(barfsuite.ui.Lang.t("Out-of-scope history logging", "Registro de histórico fora do escopo"), SettingsPage.Kind.PROJECT,
                barfsuite.ui.Lang.t("With out-of-scope logging disabled, the proxy still forwards all traffic but records only in-scope traffic in the "
              + "history, the site map and the Logger, so that unrelated browser traffic to other sites is not stored in the project.",
              "Com o registro fora do escopo desativado, o proxy ainda encaminha todo o tráfego, mas registra apenas tráfego dentro do escopo no "
              + "histórico, no mapa do site e no Logger, para que tráfego de navegador não relacionado a outros sites não seja armazenado no projeto."),
                () -> { s.setBool(ProjectOptions.LOG_OUT_OF_SCOPE, true); s.set(ProjectOptions.OUT_OF_SCOPE_CHOICE, "ask"); show.run(); },
                SettingsPage.check(s, ProjectOptions.LOG_OUT_OF_SCOPE, true, barfsuite.ui.Lang.t("Log out-of-scope traffic", "Registrar tráfego fora do escopo")),
                SettingsPage.line(22, Sections.caption(barfsuite.ui.Lang.t("When an item is added to scope:", "Quando um item é adicionado ao escopo:")), 7, onScope));
    }

    /** Project > Logging: what the project file keeps of an audit and of large responses. */
    static void file(SettingsPage p, SuiteContext ctx) {
        Settings s = ctx.settings();
        JTextField cap = SettingsPage.number(s, ProjectOptions.BODY_CAP_KB, 0, 8);
        p.block(barfsuite.ui.Lang.t("Project file contents", "Conteúdo do arquivo do projeto"), SettingsPage.Kind.PROJECT,
                barfsuite.ui.Lang.t("An audit sends thousands of probe requests per endpoint. By default the project stores each probe's request and response "
              + "headers and the response length, and excludes the response body; each finding retains its own full request and response.",
              "Uma auditoria envia milhares de requisições de sondagem por endpoint. Por padrão, o projeto armazena os cabeçalhos de requisição e "
              + "resposta de cada sondagem e o tamanho da resposta, e exclui o corpo da resposta; cada achado retém sua própria requisição e resposta completas."),
                () -> { s.setBool(ProjectOptions.KEEP_AUDIT_BODIES, false); s.setInt(ProjectOptions.BODY_CAP_KB, 0); cap.setText("0"); },
                SettingsPage.check(s, ProjectOptions.KEEP_AUDIT_BODIES, false, barfsuite.ui.Lang.t("Keep full audit responses in the project (much larger file)", "Manter respostas de auditoria completas no projeto (arquivo muito maior)")),
                SettingsPage.line(22, Sections.caption(barfsuite.ui.Lang.t("Maximum response body size:", "Tamanho máximo do corpo de resposta:")), 7, cap, 5, Sections.caption("KB")),
                Sections.text(barfsuite.ui.Lang.t("0 stores every body in full. With a limit set, a larger response body is truncated to the limit when the project is "
                        + "written, and the viewer indicates this; the full length is recorded. Useful for sites that serve large downloads or media through the proxy.",
                        "0 armazena todos os corpos por completo. Com um limite definido, um corpo de resposta maior é truncado ao limite quando o projeto é "
                        + "gravado, e o visualizador indica isso; o tamanho completo é registrado. Útil para sites que servem downloads grandes ou mídia pelo proxy.")));
    }

    /** Suite > Performance: how much audit and WebSocket traffic the session holds in memory. */
    static void memory(SettingsPage p, SuiteContext ctx) {
        Settings s = ctx.settings();
        JTextField mem = SettingsPage.number(s, ProjectOptions.AUDIT_MEMORY_MB, ProjectOptions.DEFAULT_AUDIT_MEMORY_MB, 8);
        JTextField ws = SettingsPage.number(s, ProjectOptions.WS_MEMORY_MB, ProjectOptions.DEFAULT_WS_MEMORY_MB, 8);
        // The stores take the new caps as they are typed.
        java.util.function.Consumer<String> apply = key -> {
            if (ProjectOptions.AUDIT_MEMORY_MB.equals(key)) ctx.store().setAuditCapBytes(ProjectOptions.auditMemoryBytes(s));
            if (ProjectOptions.WS_MEMORY_MB.equals(key)) ctx.wsStore().setCapBytes(ProjectOptions.wsMemoryBytes(s));
        };
        for (JTextField f : new JTextField[] { mem, ws }) {
            String key = f == mem ? ProjectOptions.AUDIT_MEMORY_MB : ProjectOptions.WS_MEMORY_MB;
            f.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) { apply.accept(key); }
                public void removeUpdate(javax.swing.event.DocumentEvent e) { apply.accept(key); }
                public void changedUpdate(javax.swing.event.DocumentEvent e) { apply.accept(key); }
            });
        }
        JLabel a = Sections.caption(barfsuite.ui.Lang.t("Audit traffic kept in memory:", "Tráfego de auditoria mantido em memória:")), w = Sections.caption(barfsuite.ui.Lang.t("WebSocket frames kept in memory:", "Quadros WebSocket mantidos em memória:"));
        int width = Math.max(a.getPreferredSize().width, w.getPreferredSize().width);
        a.setPreferredSize(new Dimension(width, 18));
        w.setPreferredSize(new Dimension(width, 18));
        p.block(barfsuite.ui.Lang.t("Traffic kept in memory", "Tráfego mantido em memória"), SettingsPage.Kind.PROJECT,
                barfsuite.ui.Lang.t("The Logger shows every probe sent by an audit while the session is open. Beyond these limits, the oldest probes and frames "
              + "are discarded as new ones arrive, so that a long audit cannot exhaust memory. 0 disables the limit. Findings, crawl traffic and "
              + "manual traffic are never discarded.",
              "O Logger mostra cada sondagem enviada por uma auditoria enquanto a sessão está aberta. Além desses limites, as sondagens e quadros mais "
              + "antigos são descartados à medida que novos chegam, para que uma auditoria longa não esgote a memória. 0 desativa o limite. Achados, "
              + "tráfego de rastreamento e tráfego manual nunca são descartados."),
                () -> { mem.setText(String.valueOf(ProjectOptions.DEFAULT_AUDIT_MEMORY_MB)); ws.setText(String.valueOf(ProjectOptions.DEFAULT_WS_MEMORY_MB)); },
                SettingsPage.line(22, a, 7, mem, 5, Sections.caption("MB")),
                SettingsPage.line(22, w, 7, ws, 5, Sections.caption("MB")));
    }
}
