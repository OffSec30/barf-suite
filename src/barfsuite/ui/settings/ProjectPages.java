package barfsuite.ui.settings;

import barfsuite.core.ResourcePool;
import barfsuite.core.Settings;
import barfsuite.core.SuiteContext;
import barfsuite.oast.Collaborator;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.ScopeEditor;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.List;

/** Settings > Project pages: Scope, Collaborator, Tasks, Automatic backup, Logging. */
public final class ProjectPages {
    private ProjectPages() {}

    public static SettingsPage scope(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        p.block(Lang.t("Target scope", "Escopo do alvo"), SettingsPage.Kind.PROJECT,
                Lang.t("Target scope is a key configuration setting. It controls which hosts and URLs the tools treat as in scope: "
              + "the site map, the proxy history and the scanner can all be limited to it.",
                       "O escopo do alvo é uma configuração essencial. Ele controla quais hosts e URLs as ferramentas tratam como no escopo: "
              + "o mapa do site, o histórico do proxy e o scanner podem todos ser limitados a ele."),
                null, new ScopeEditor(ctx, ctx.scope()));
        JRadioButton[] r = SettingsPage.radios(s, "scope.outOfScope.mode", "suite", new String[]{"suite", "custom"},
                Lang.t("Use suite scope [defined above]", "Usar o escopo da suíte [definido acima]"), Lang.t("Use custom scope", "Usar escopo personalizado"));
        JCheckBox drop = SettingsPage.check(s, "scope.dropOutOfScope", false, Lang.t("Drop all out-of-scope requests", "Descartar todas as requisições fora do escopo"));
        // The custom scope has its own tables, shown only while it is the one in use.
        ScopeEditor custom = new ScopeEditor(ctx, ctx.dropScope(), "scope.outOfScope.advanced", false);
        JPanel customHolder = new JPanel(new BorderLayout());
        customHolder.setOpaque(false);
        customHolder.setBorder(Ui.pad(10, 12, 0, 0));
        customHolder.add(custom, BorderLayout.CENTER);
        // The custom scope is kept as it is edited; the listener is named so
        // the page can take it back when the Settings window closes, instead
        // of leaving one more behind on every open.
        SuiteContext.ScopeListener scopeSaver = ctx::saveDropScope;
        ctx.addScopeListener(scopeSaver);
        p.onClose(() -> ctx.removeScopeListener(scopeSaver));
        Runnable show = () -> {
            for (JRadioButton b : r) b.setEnabled(drop.isSelected());
            customHolder.setVisible(drop.isSelected() && r[1].isSelected());
            customHolder.revalidate();
        };
        drop.addItemListener(e -> show.run());
        for (JRadioButton b : r) b.addItemListener(e -> show.run());
        show.run();
        p.block(Lang.t("Out-of-scope request handling", "Tratamento de requisições fora do escopo"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to prevent the tools from sending any requests to out-of-scope hosts, by dropping them at the proxy.",
                       "Use estas configurações para impedir que as ferramentas enviem requisições a hosts fora do escopo, descartando-as no proxy."),
                () -> { s.setBool("scope.dropOutOfScope", false); s.set("scope.outOfScope.mode", "suite"); r[0].setSelected(true); },
                drop, barfsuite.ui.Sections.gap(4),
                OptionsPage.indent(Ui.vbox(r[0], Box.createVerticalStrut(3), r[1]), 12),
                customHolder);
        ProjectExtras.history(p, ctx);
        return p;
    }

    public static SettingsPage collaborator(SuiteContext ctx) {
        Settings s = ctx.settings();
        Collaborator collab = ctx.collaborator();
        SettingsPage p = new SettingsPage();
        String saved = s.get("oast.mode", "");
        String mode = saved.equals("none") || saved.equals("private") || saved.equals("default") ? saved
                : s.get(Collaborator.SERVER_KEY, "").isEmpty() ? "default" : "private";
        JRadioButton useDefault = Ui.radio("Use the default Collaborator server", "Usar o servidor Collaborator padrão", "default".equals(mode));
        JRadioButton none = Ui.radio("Don't use Collaborator", "Não usar o Collaborator", "none".equals(mode));
        JRadioButton priv = Ui.radio("Use a private Collaborator server:", "Usar um servidor Collaborator privado:", "private".equals(mode));
        ButtonGroup g = new ButtonGroup();
        g.add(useDefault); g.add(none); g.add(priv);
        JTextField server = Ui.field("private".equals(mode) ? s.get(Collaborator.SERVER_KEY, "") : "");
        JTextField polling = Ui.field(s.get("oast.polling", ""));
        JTextField token = Ui.field(s.get(Collaborator.TOKEN_KEY, ""));
        JCheckBox unencrypted = SettingsPage.check(s, "oast.pollHttp", false, Lang.t("Poll over unencrypted HTTP", "Consultar por HTTP não criptografado"));
        Runnable apply = () -> {
            String m = none.isSelected() ? "none" : priv.isSelected() ? "private" : "default";
            s.set("oast.mode", m);
            s.set(Collaborator.SERVER_KEY, priv.isSelected() ? server.getText().strip() : "");
            s.set("oast.polling", polling.getText().strip());
            s.set(Collaborator.TOKEN_KEY, token.getText().strip());
            boolean on = !none.isSelected();
            server.setEnabled(priv.isSelected()); polling.setEnabled(priv.isSelected()); token.setEnabled(priv.isSelected());
            unencrypted.setEnabled(on);
        };
        for (AbstractButton b : new AbstractButton[]{useDefault, none, priv}) b.addItemListener(e -> apply.run());
        for (JTextField f : new JTextField[]{server, polling, token}) f.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { apply.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { apply.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { apply.run(); }
        });
        apply.run();
        JButton health = Ui.button("Run health check...", "Executar verificação de saúde ...",
                "restart the Collaborator client and report whether it registered", "reinicia o cliente Collaborator e informa se ele se registrou");
        health.addActionListener(e -> {
            String err = collab.start();
            JOptionPane.showMessageDialog(health, err == null
                    ? Lang.t("Health check passed. Registered with ", "Verificação de saúde concluída. Registrado em ") + collab.serverUrl() + Lang.t("\nPayload host: ", "\nHost de payload: ") + collab.payloadHost()
                    : Lang.t("Health check failed: ", "Falha na verificação de saúde: ") + err, Lang.t("Collaborator health check", "Verificação de saúde do Collaborator"), err == null ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.WARNING_MESSAGE);
        });
        Ui.sizedAlike(316, server, polling, token);
        JLabel[] labels = { barfsuite.ui.Sections.caption(Lang.t("Server location:", "Localização do servidor:")), barfsuite.ui.Sections.caption(Lang.t("Polling location (optional):", "Localização de consulta (opcional):")),
                barfsuite.ui.Sections.caption(Lang.t("Auth token (optional):", "Token de autenticação (opcional):")) };
        int labelColumn = Ui.column(142, Ui.PLAIN, Lang.t("Polling location (optional):", "Localização de consulta (opcional):"));
        for (JLabel l : labels) l.setPreferredSize(new Dimension(labelColumn, Ui.tall(18)));
        JPanel block = p.block(Lang.t("Collaborator server", "Servidor Collaborator"), SettingsPage.Kind.BOTH,
                Lang.t("The Collaborator server is an external service that Barf Suite can use to help discover many kinds of vulnerabilities, by capturing "
              + "the out-of-band interactions (DNS, HTTP, SMTP) that a target makes with hostnames injected by the scanner. You can use the default "
              + "public server, or deploy your own instance and use that.",
                       "O servidor Collaborator é um serviço externo que o Barf Suite pode usar para ajudar a descobrir muitos tipos de vulnerabilidades, capturando "
              + "as interações fora de banda (DNS, HTTP, SMTP) que um alvo faz com nomes de host injetados pelo scanner. Você pode usar o servidor "
              + "público padrão ou implantar sua própria instância e usá-la."),
                () -> { useDefault.setSelected(true); server.setText(""); polling.setText(""); token.setText(""); s.setBool("oast.pollHttp", false); },
                SettingsPage.overrideRow(s, "oast.overrideProject"),
                useDefault, none, priv,
                barfsuite.ui.Sections.gap(0),
                OptionsPage.indent(Ui.vbox(SettingsPage.line(22, labels[0], server), Box.createVerticalStrut(5),
                        SettingsPage.line(22, labels[1], polling), Box.createVerticalStrut(5),
                        SettingsPage.line(22, labels[2], token)), 20),
                barfsuite.ui.Sections.gap(5),
                unencrypted, barfsuite.ui.Sections.gap(5), health);
        block.setBorder(BorderFactory.createCompoundBorder(Ui.pad(Math.max(0, 4 - Ui.fontGrowth()), 0, 0, 0), block.getBorder()));
        return p;
    }

    public static SettingsPage tasks(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        p.block(Lang.t("Resource pools", "Grupos de recursos"), SettingsPage.Kind.PROJECT,
                Lang.t("A resource pool is a grouping of tasks that share a quota of network resources. Each resource pool can have its own throttling "
              + "settings, controlling the number of concurrent requests that can be made, the rate at which those requests can be made, or both.",
                       "Um grupo de recursos é um conjunto de tarefas que compartilham uma cota de recursos de rede. Cada grupo pode ter suas próprias "
              + "configurações de limitação, controlando o número de requisições simultâneas, a taxa com que podem ser feitas, ou ambos."),
                null, poolsTable(p));
        JRadioButton[] r = SettingsPage.radios(s, "tasks.autostart", "start", new String[]{"start", "pause"}, Lang.t("Start tasks", "Iniciar tarefas"), Lang.t("Pause tasks", "Pausar tarefas"));
        JPanel pause = OptionsPage.indent(r[1], 0);
        pause.setBorder(Ui.pad(4, 2, 0, 0));
        pause.setPreferredSize(new Dimension(r[1].getPreferredSize().width + 2, r[1].getPreferredSize().height + 4));   // room for the inset, or the label is cut
        p.block(Lang.t("New task auto-start", "Início automático de novas tarefas"), SettingsPage.Kind.PROJECT,
                Lang.t("Use this setting to control whether tasks automatically start when they are created.",
                       "Use esta configuração para controlar se as tarefas iniciam automaticamente ao serem criadas."),
                () -> { s.set("tasks.autostart", "start"); r[0].setSelected(true); }, r[0], pause);
        p.block(Lang.t("Schedule tasks", "Agendar tarefas"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to specify defined times at which tasks are performed. Specify a time as HH:mm, or yyyy-MM-dd HH:mm for a single date. Specify a task as Pause tasks, Resume tasks, or a URL to scan.",
                       "Use estas configurações para definir horários em que tarefas são executadas. Informe um horário como HH:mm, ou yyyy-MM-dd HH:mm para uma data única. Informe a tarefa como Pausar tarefas, Retomar tarefas, ou uma URL para scan."),
                null, new KeyedTable(s, "tasks.schedule", new String[]{"Time", "Repeat", "Task"}, 150, "Add", "Edit", "Remove")
                        .size(450, 150).widths(Ui.unwide(75), Ui.unwide(75), 450 - 2 * Ui.unwide(75) - 2)   /* Time and Repeat stay 75 wide */.choices("Repeat", barfsuite.core.TaskSchedule.ONCE, barfsuite.core.TaskSchedule.DAILY));
        return p;
    }

    /**
     * The resource pools table, with its registry listener handed to the page:
     * the listener is named, so the Settings window removes it when it closes
     * rather than accumulating one per open of the page.
     */
    private static PoolsTable poolsTable(SettingsPage p) {
        PoolsTable t = new PoolsTable();
        p.onClose(() -> ResourcePool.removeListener(t.watcher));
        return t;
    }

    /** The project's resource pools with New / Edit / Delete. */
    private static final class PoolsTable extends JPanel {
    public static final long serialVersionUID = 2294124844782592323L;
        private final AbstractTableModel model = new AbstractTableModel() {
            private final String[] cols = {Lang.t("Resource pool", "Grupo de recursos"), Lang.t("Running tasks", "Tarefas em execução"), Lang.t("Concurrent requests", "Requisições simultâneas"), Lang.t("Request delay", "Atraso entre requisições"), Lang.t("Random delay", "Atraso aleatório"), Lang.t("Delay increment", "Incremento de atraso"), Lang.t("Auto throttle", "Limitação automática")};
            @Override public int getRowCount() { return ResourcePool.all().size(); }
            @Override public int getColumnCount() { return cols.length; }
            @Override public String getColumnName(int c) { return cols[c]; }
            @Override public Object getValueAt(int r, int c) {
                ResourcePool x = ResourcePool.all().get(r);
                return switch (c) { case 0 -> x.name(); case 1 -> "0"; case 2 -> x.limitConcurrent() ? String.valueOf(x.concurrent()) : Lang.t("Unlimited", "Ilimitado");
                    case 3 -> x.requestDelayText(); case 4 -> x.randomDelayText(); case 5 -> x.delayIncrementText(); default -> x.autoThrottleText(); };
            }
        };
        /** The listener this table registered with the pool registry; the Settings window removes it when it closes. */
        final Runnable watcher = () -> SwingUtilities.invokeLater(model::fireTableDataChanged);

        PoolsTable() {
            super(new BorderLayout(5, 0));
            setOpaque(false);
            JTable t = new JTable(model);
            Ui.styleTable(t);
            t.putClientProperty(Ui.KEEP_WIDTHS, Boolean.TRUE);
            t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            Ui.exactWidths(t, 119, 84, 113, 84, 84, 95, 79);
            JButton neu = Ui.button(Lang.t("New...", "Novo...")), edit = Ui.button(Lang.t("Edit", "Editar")), del = Ui.button(Lang.t("Delete", "Excluir"));
            neu.addActionListener(e -> { ResourcePool x = dialog(null); if (x != null) ResourcePool.add(x); });
            edit.addActionListener(e -> { int i = t.getSelectedRow(); if (i >= 0) { ResourcePool x = ResourcePool.all().get(i); if (dialog(x) != null) ResourcePool.changed(); } });
            del.addActionListener(e -> { int i = t.getSelectedRow(); if (i >= 0) ResourcePool.remove(ResourcePool.all().get(i)); });
            ResourcePool.addListener(watcher);
            Ui.sizedAlike(79, neu, edit, del);
            add(Ui.buttonColumn(neu, edit, del), BorderLayout.WEST);
            add(barfsuite.ui.Sections.withArrow(Ui.scroll(t), 660, 150), BorderLayout.CENTER);
        }
        private ResourcePool dialog(ResourcePool editing) {
            ResourcePool x = editing == null ? new ResourcePool("") : editing;
            JTextField name = Ui.field(x.name());
            JCheckBox limit = Ui.check("Maximum concurrent requests:", "Máximo de requisições simultâneas:", x.limitConcurrent());
            JSpinner conc = new JSpinner(new SpinnerNumberModel(x.concurrent(), 1, 100, 1));
            JCheckBox delayOn = Ui.check("Delay between requests:", "Atraso entre requisições:", x.delayOn());
            JSpinner delay = new JSpinner(new SpinnerNumberModel(x.delayMs(), 0, 60000, 50));
            JRadioButton fixed = Ui.radio("Fixed", "Fixo", x.delayMode() == ResourcePool.DelayMode.FIXED);
            JRadioButton random = Ui.radio("With random variations", "Com variações aleatórias", x.delayMode() == ResourcePool.DelayMode.RANDOM);
            JRadioButton inc = Ui.radio("Increase delay in increments of:", "Aumentar o atraso em incrementos de:", x.delayMode() == ResourcePool.DelayMode.INCREMENT);
            ButtonGroup g = new ButtonGroup(); g.add(fixed); g.add(random); g.add(inc);
            JSpinner incMs = new JSpinner(new SpinnerNumberModel(x.incrementMs(), 0, 60000, 50));
            JCheckBox throttle = Ui.check("Automatic throttling", "Limitação automática", x.throttleOn());
            JCheckBox t429 = Ui.check("429", x.throttle429()), t503 = Ui.check("503", x.throttle503());
            JTextField other = Ui.field(x.throttleOther());
            JPanel form = Ui.vbox(Ui.row(Ui.label(Lang.t("Name:", "Nome:")), name), Ui.row(limit, conc), Ui.row(delayOn, delay, Ui.label("ms")),
                    OptionsPage.indent(Ui.vbox(fixed, random, Ui.row(inc, incMs, Ui.label("ms"))), 24),
                    throttle, OptionsPage.indent(Ui.row(t429, t503, Ui.label(Lang.t("Other:", "Outro:")), other), 24));
            form.setBorder(Ui.pad(10, 10, 10, 10));
            int ok = JOptionPane.showConfirmDialog(this, form, editing == null ? Lang.t("New resource pool", "Novo grupo de recursos") : Lang.t("Edit resource pool", "Editar grupo de recursos"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) return null;
            if (editing == null || !ResourcePool.DEFAULT_NAME.equals(x.name())) x.setName(name.getText().strip().isEmpty() ? "Resource pool" : name.getText().strip());
            x.setLimitConcurrent(limit.isSelected()); x.setConcurrent((Integer) conc.getValue());
            x.setDelayOn(delayOn.isSelected()); x.setDelayMs((Integer) delay.getValue());
            x.setDelayMode(random.isSelected() ? ResourcePool.DelayMode.RANDOM : inc.isSelected() ? ResourcePool.DelayMode.INCREMENT : ResourcePool.DelayMode.FIXED);
            x.setIncrementMs((Integer) incMs.getValue());
            x.setThrottleOn(throttle.isSelected()); x.setThrottle429(t429.isSelected()); x.setThrottle503(t503.isSelected()); x.setThrottleOther(other.getText().strip());
            return x;
        }
    }

    public static SettingsPage backup(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        boolean disk = ctx.projectFile() != null;
        JCheckBox auto = SettingsPage.check(s, "backup.auto", false, Lang.t("Automatically back up the project every", "Fazer backup automático do projeto a cada"));
        JTextField mins = SettingsPage.number(s, "backup.minutes", 30, 5);
        JCheckBox inScope = SettingsPage.check(s, "backup.inScopeOnly", false, Lang.t("Include in-scope items only", "Incluir apenas itens no escopo"));
        JCheckBox progress = SettingsPage.check(s, "backup.progress", false, Lang.t("Show progress dialog during backups", "Mostrar diálogo de progresso durante os backups"));
        JCheckBox delete = SettingsPage.check(s, "backup.deleteOnExit", false, Lang.t("Delete backup file on clean shutdown of Barf Suite", "Excluir arquivo de backup ao encerrar o Barf Suite normalmente"));
        Ui.sized(mins, 54);
        auto.setBorder(Ui.pad(0, 2, 0, 0));
        for (JCheckBox c : new JCheckBox[]{inScope, progress, delete}) c.setPreferredSize(new Dimension(c.getPreferredSize().width, Math.max(20, c.getPreferredSize().height)));
        String why = Lang.t("This is a temporary project, which is never written to disk. Open or create a disk project to enable backups.",
                "Este é um projeto temporário, que nunca é gravado em disco. Abra ou crie um projeto em disco para habilitar os backups.");
        for (JComponent c : new JComponent[]{auto, mins, inScope, progress, delete}) {
            c.setEnabled(disk);
            if (!disk) c.setToolTipText(why);
        }
        // The copy goes beside the project file, with .bak added to its name.
        JPanel block = p.block(Lang.t("Automatic backup [disk projects only]", "Backup automático [apenas projetos em disco]"), SettingsPage.Kind.USER,
                Lang.t("Automatic project backup saves a copy of the Barf Suite project file periodically in the background. Use these settings to "
              + "configure automatic project backups in Barf Suite.",
                       "O backup automático do projeto salva uma cópia do arquivo de projeto do Barf Suite periodicamente em segundo plano. Use estas configurações para "
              + "configurar os backups automáticos no Barf Suite."),
                () -> SettingsPage.clearPrefix(s, "backup."),
                Ui.vbox(SettingsPage.line(22, auto, 7, mins, 5, barfsuite.ui.Sections.caption(Lang.t("minutes", "minutos"))), Box.createVerticalStrut(5 + Ui.fontGrowth()),
                        OptionsPage.indent(inScope, 19), Box.createVerticalStrut(5 + Ui.fontGrowth()), OptionsPage.indent(progress, 19),
                        Box.createVerticalStrut(5 + Ui.fontGrowth()), OptionsPage.indent(delete, 19)));
        block.setBorder(BorderFactory.createCompoundBorder(Ui.pad(4, 0, 0, 0), block.getBorder()));
        return p;
    }

    public static SettingsPage logging(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        String[] names = {Lang.t("All tools:", "Todas as ferramentas:"), "Proxy:", "Scanner:", "Intruder:", "Repeater:", "Sequencer:", Lang.t("Extensions:", "Extensões:")};
        String[] tools = barfsuite.core.TrafficLog.TOOLS;
        // Measured: the name column is 82 wide and the first tick column 84, 87 and 94 at the usual 13px.
        int g = Ui.fontGrowth(), nameW = 82 + Math.round(2.5f * g), reqW = 84 + 5 * g, rowH = Ui.tall(18);
        java.util.List<JCheckBox> boxes = new java.util.ArrayList<>();
        java.util.List<Component> rows = new java.util.ArrayList<>();
        for (int i = 0; i < tools.length; i++) {
            JLabel label = barfsuite.ui.Sections.caption(names[i]);
            label.setPreferredSize(new Dimension(nameW, rowH));
            JCheckBox req = logBox(s, tools[i], false), resp = logBox(s, tools[i], true);
            req.setPreferredSize(new Dimension(reqW, rowH));
            boxes.add(req); boxes.add(resp);
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            row.setOpaque(false);
            resp.setPreferredSize(new Dimension(resp.getPreferredSize().width, rowH));
            row.add(label); row.add(req); row.add(resp);
            row.setBorder(Ui.pad(1, 0, 0, 0));   // FlowLayout centres its row, so 1 above is 1 below as well
            row.setPreferredSize(new Dimension(nameW + reqW + resp.getPreferredSize().width, rowH + 2));
            rows.add(row);
            if (i == 0) rows.add(barfsuite.ui.Sections.gap(0));   // "All tools" stands apart from the tools themselves
        }
        p.block(Lang.t("Logging", "Registro em log"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to control logging of HTTP requests and responses to log files.",
                       "Use estas configurações para controlar o registro de requisições e respostas HTTP em arquivos de log."),
                () -> { SettingsPage.clearPrefix(s, "logging."); for (JCheckBox b : boxes) b.setSelected(false); },
                rows.toArray(new Component[0]));
        ProjectExtras.file(p, ctx);
        return p;
    }

    /**
     * A logging tick box. Ticking it asks which file to log to, as each box
     * has a file of its own; backing out of the question leaves it unticked.
     */
    private static JCheckBox logBox(Settings s, String tool, boolean response) {
        String key = barfsuite.core.TrafficLog.key(tool, response), fileKey = barfsuite.core.TrafficLog.fileKey(tool, response);
        JCheckBox box = Ui.check(response ? Lang.t("Responses", "Respostas") : Lang.t("Requests", "Requisições"), "true".equals(s.get(key, "false")));
        Runnable tip = () -> box.setToolTipText(box.isSelected() ? Lang.t("Logging to ", "Registrando em ") + s.get(fileKey, "") : null);
        tip.run();
        box.addActionListener(e -> {
            if (!box.isSelected()) { s.set(key, "false"); tip.run(); return; }
            JFileChooser fc = new barfsuite.ui.FileChooser();
            fc.setDialogTitle(Lang.t("Select a log file", "Escolher um arquivo de log"));
            String before = s.get(fileKey, "");
            if (!before.isBlank()) fc.setSelectedFile(new java.io.File(before));
            if (fc.showSaveDialog(SwingUtilities.getWindowAncestor(box)) != JFileChooser.APPROVE_OPTION) { box.setSelected(false); return; }
            s.set(fileKey, fc.getSelectedFile().getAbsolutePath());
            s.set(key, "true");
            tip.run();
        });
        return box;
    }
}
