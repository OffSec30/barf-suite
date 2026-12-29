package barfsuite.ui.settings;

import barfsuite.core.Settings;
import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.OptionsPage;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.Dimension;

/** Settings > Network pages: Connections, DNS, TLS, HTTP. */
public final class NetworkPages {
    private NetworkPages() {}

    public static SettingsPage connections(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        p.block(Lang.t("Platform authentication", "Autenticação de plataforma"), SettingsPage.Kind.BOTH,
                Lang.t("You can configure Barf Suite to carry out platform authentication to destination web servers automatically (Basic, NTLM, Digest). Use these settings to manage your platform authentication credentials, per destination host.",
                       "Você pode configurar o Barf Suite para realizar autenticação de plataforma com servidores web de destino automaticamente (Basic, NTLM, Digest). Use estas configurações para gerenciar suas credenciais de autenticação de plataforma, por host de destino."),
                () -> { s.setBool("auth.platform", true); s.set("auth.platform.rows", ""); s.setBool("auth.prompt", false); },
                SettingsPage.overrideRow(s, "auth.overrideProject"),
                SettingsPage.check(s, "auth.platform", true, Lang.t("Do platform authentication", "Fazer autenticação de plataforma")),
                barfsuite.ui.Sections.gap(5),
                new KeyedTable(s, "auth.platform.rows", new String[]{"Enabled", "Destination host", "Type", "Username", "Password", "Domain", "Domain hostname"}, 150)
                        .hide("Password").choices("Type", "Basic", "NTLMv2", "Digest").size(510, 150).buttons(87, 32, 10).widths(60, 149, 72, 60, 60, 109),
                barfsuite.ui.Sections.gap(5),
                SettingsPage.check(s, "auth.prompt", false, Lang.t("Prompt for credentials on platform authentication failure",
                        "Pedir credenciais em falha de autenticação de plataforma")));
        p.block(Lang.t("Timeouts", "Tempos limite"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to specify the timeouts to be used for various network tasks. Values are in seconds. If an option is set to zero or left blank, then that function will never time out.",
                       "Use estas configurações para definir os tempos limite usados em várias tarefas de rede. Os valores estão em segundos. Se uma opção for definida como zero ou deixada em branco, essa função nunca irá expirar."),
                () -> { s.setInt("timeout.connect", 120); s.setInt("timeout.read", 120); s.setInt("timeout.openEnded", 10); s.setInt("timeout.dns", 300); s.setInt("timeout.dnsFailed", 60); },
                OptionsPage.fieldRow(Lang.t("Connect:", "Conexão:"), SettingsPage.number(s, "timeout.connect", 120, 6), ""),
                OptionsPage.fieldRow(Lang.t("Normal:", "Normal:"), SettingsPage.number(s, "timeout.read", 120, 6), ""),
                OptionsPage.fieldRow(Lang.t("Open-ended responses:", "Respostas abertas:"), SettingsPage.number(s, "timeout.openEnded", 10, 6), ""),
                OptionsPage.fieldRow(Lang.t("Domain name resolution:", "Resolução de nomes de domínio:"), SettingsPage.number(s, "timeout.dns", 300, 6), ""),
                OptionsPage.fieldRow(Lang.t("Failed domain name resolution:", "Falha na resolução de nomes de domínio:"), SettingsPage.number(s, "timeout.dnsFailed", 60, 6), ""));
        p.block(Lang.t("Upstream proxy servers", "Servidores proxy de upstream"), SettingsPage.Kind.BOTH,
                Lang.t("Use these settings to control whether Barf Suite sends outgoing requests to an upstream proxy server, or directly to the destination web server. "
              + "The first rule that matches each destination host is used. To send all traffic to a single proxy server, create a rule with * as the destination host.",
                       "Use estas configurações para controlar se o Barf Suite envia requisições de saída para um servidor proxy de upstream ou diretamente ao servidor web de destino. "
              + "A primeira regra que corresponder a cada host de destino é usada. Para enviar todo o tráfego a um único servidor proxy, crie uma regra com * como host de destino."),
                null,
                SettingsPage.overrideRow(s, "upstream.overrideProject"),
                new barfsuite.proxy.UpstreamProxyPanel(ctx));
        // A small switch with its label, as the reference sets this one option.
        barfsuite.ui.SmallSwitch socksSwitch = new barfsuite.ui.SmallSwitch(s.getBool("socks.enabled", false));
        socksSwitch.setOnToggle(() -> s.setBool("socks.enabled", socksSwitch.isOn()));
        // Named, so the page can take the listener back when the Settings
        // window closes instead of leaving one more behind on every open.
        java.util.function.Consumer<String> socksWatch = k -> { if (k.equals("socks.enabled")) SwingUtilities.invokeLater(() -> socksSwitch.setOn(s.getBool("socks.enabled", false))); };
        s.addListener(socksWatch);
        p.onClose(() -> s.removeListener(socksWatch));
        JLabel socksLabel = barfsuite.ui.Sections.caption(Lang.t("Use SOCKS proxy", "Usar proxy SOCKS"));
        socksLabel.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { socksSwitch.dispatchEvent(SwingUtilities.convertMouseEvent(socksLabel, e, socksSwitch)); }
        });
        JPanel useSocks = SettingsPage.line(20, 2, socksSwitch, 6, socksLabel);
        JLabel socksStatus = Ui.label(s.get("socks.host", "").isEmpty() ? Lang.t("No proxy configured.", "Nenhum proxy configurado.")
                : Lang.t("SOCKS proxy: ", "Proxy SOCKS: ") + s.get("socks.host", "") + ":" + s.get("socks.port", "1080"));
        JButton configure = Ui.button("Configure", "Configurar",
                "set the SOCKS proxy host, port and credentials", "define o host, a porta e as credenciais do proxy SOCKS");
        configure.addActionListener(e -> {
            JTextField host = Ui.field(s.get("socks.host", "")), port = Ui.shortField(s.get("socks.port", "1080")), user = Ui.field(s.get("socks.user", ""));
            String storedPass = s.get("socks.password", "");
            if (storedPass.isEmpty()) {
                String fromStore = barfsuite.core.SecretsStore.get("socks");
                if (fromStore != null) storedPass = fromStore;
            }
            JPasswordField pass = Ui.passwordField(storedPass);
            pass.setFont(Ui.PLAIN);
            JCheckBox dns = Ui.check("Do DNS lookups over SOCKS proxy", "Fazer consultas DNS pelo proxy SOCKS", s.getBool("socks.dns", true));
            JPanel form = Ui.vbox(Ui.form(Lang.t("Host:", "Host:"), host, Lang.t("Port:", "Porta:"), port, Lang.t("Username:", "Usuário:"), user, Lang.t("Password:", "Senha:"), pass), dns);
            form.setBorder(Ui.pad(10, 10, 10, 10));
            if (JOptionPane.showConfirmDialog(configure, form, Lang.t("SOCKS proxy", "Proxy SOCKS"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
            s.set("socks.host", host.getText().strip()); s.set("socks.port", port.getText().strip()); s.set("socks.user", user.getText().strip());
            // The SOCKS password lives in the secrets file, owner-only, never in the preferences.
            barfsuite.core.SecretsStore.set("socks", new String(pass.getPassword()));
            s.remove("socks.password");
            s.setBool("socks.dns", dns.isSelected());
            socksStatus.setText(host.getText().isBlank() ? Lang.t("No proxy configured.", "Nenhum proxy configurado.")
                    : Lang.t("SOCKS proxy: ", "Proxy SOCKS: ") + host.getText().strip() + ":" + port.getText().strip());
        });
        Ui.sized(configure, 98);
        int in = 22 + 3 * Ui.fontGrowth();   // what belongs to the switch stands in from it
        p.block(Lang.t("SOCKS proxy", "Proxy SOCKS"), SettingsPage.Kind.BOTH,
                Lang.t("Use these settings to configure Barf Suite to use a SOCKS proxy for all outgoing communications. This setting is applied at the TCP level, "
              + "and all outbound requests will be sent via this proxy. If you have configured rules for upstream HTTP proxy servers, then requests to "
              + "upstream proxies will be sent via the SOCKS proxy configured here.",
                       "Use estas configurações para fazer o Barf Suite usar um proxy SOCKS para todas as comunicações de saída. Esta configuração é aplicada no nível TCP, "
              + "e todas as requisições de saída serão enviadas por este proxy. Se você tiver regras para servidores proxy HTTP de upstream, as requisições "
              + "aos proxies de upstream serão enviadas pelo proxy SOCKS configurado aqui."),
                () -> SettingsPage.clearPrefix(s, "socks."),
                SettingsPage.overrideRow(s, "socks.overrideProject"),
                useSocks, barfsuite.ui.Sections.gap(0),
                OptionsPage.indent(socksStatus, in), barfsuite.ui.Sections.gap(2),
                OptionsPage.indent(configure, in), barfsuite.ui.Sections.gap(3),
                OptionsPage.indent(barfsuite.ui.Sections.caption(Lang.t("If you want certain hosts to bypass the SOCKS proxy, specify them here.",
                        "Se quiser que certos hosts ignorem o proxy SOCKS, especifique-os aqui.")), in),
                barfsuite.ui.Sections.fill(hostList(s, "socks.bypass", in)));
        return p;
    }

    /**
     * A plain list of hosts kept one to a line under {@code key}: Paste, Load, Remove
     * and Clear beside a box without a header, and Add with its field beneath.
     */
    private static JPanel hostList(Settings s, String key, int indent) {
        DefaultListModel<String> model = new DefaultListModel<>();
        for (String line : s.get(key, "").split("\n")) {
            String h = line.split("\t", -1)[0].strip();
            if (!h.isEmpty()) model.addElement(h);
        }
        Runnable store = () -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < model.size(); i++) sb.append(model.get(i)).append('\n');
            s.set(key, sb.toString());
        };
        java.util.function.Consumer<String> addAll = text -> {
            for (String line : text.split("\\R")) {
                String h = line.strip();
                if (!h.isEmpty() && !model.contains(h)) model.addElement(h);
            }
            store.run();
        };
        JList<String> list = new JList<>(model);
        list.setFont(Ui.PLAIN);
        JTextField entry = Ui.field("");
        entry.putClientProperty("JTextField.placeholderText", Lang.t("Enter a new item", "Digite um novo item"));
        entry.putClientProperty(Ui.ITALIC_PLACEHOLDER, Boolean.TRUE);
        JButton paste = Ui.button(Lang.t("Paste", "Colar")), load = Ui.button(Lang.t("Load...", "Carregar...")), remove = Ui.button(Lang.t("Remove", "Remover")), clear = Ui.button(Lang.t("Clear", "Limpar")), add = Ui.button(Lang.t("Add", "Adicionar"));
        paste.addActionListener(e -> {
            try { addAll.accept((String) java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().getData(java.awt.datatransfer.DataFlavor.stringFlavor)); }
            catch (Exception ignored) { }
        });
        load.addActionListener(e -> {
            JFileChooser fc = new barfsuite.ui.FileChooser();
            if (fc.showOpenDialog(list) != JFileChooser.APPROVE_OPTION) return;
            try { addAll.accept(java.nio.file.Files.readString(fc.getSelectedFile().toPath())); }
            catch (Exception ex) { JOptionPane.showMessageDialog(list, Ui.failure("The file could not be read", "Não foi possível ler o arquivo", ex), Lang.t("Load", "Carregar"), JOptionPane.ERROR_MESSAGE); }
        });
        remove.addActionListener(e -> {
            int[] sel = list.getSelectedIndices();
            for (int i = sel.length - 1; i >= 0; i--) model.remove(sel[i]);
            store.run();
        });
        clear.addActionListener(e -> { model.clear(); store.run(); });
        java.awt.event.ActionListener addEntry = e -> { addAll.accept(entry.getText()); entry.setText(""); };
        add.addActionListener(addEntry);
        entry.addActionListener(addEntry);

        Dimension button = new Dimension(Ui.buttonBlock(1).width, Ui.tall(22));
        for (JButton b : new JButton[] { paste, load, remove, clear, add }) b.setPreferredSize(button);
        JScrollPane box = Ui.scroll(list);
        box.setPreferredSize(new Dimension(200, 150));
        JPanel top = new JPanel(new BorderLayout(5, 0));
        top.setOpaque(false);
        top.add(Ui.buttonColumn(paste, load, remove, clear), BorderLayout.WEST);
        top.add(box, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout(5, 0));
        bottom.setOpaque(false);
        bottom.add(add, BorderLayout.WEST);
        bottom.add(entry, BorderLayout.CENTER);
        JPanel all = new JPanel(new BorderLayout(0, 5));
        all.setOpaque(false);
        all.setBorder(Ui.pad(0, indent, 0, 0));
        all.add(top, BorderLayout.CENTER);
        all.add(bottom, BorderLayout.SOUTH);
        return all;
    }

    public static SettingsPage dns(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JRadioButton[] r = SettingsPage.radios(s, "dns.mode", "system", new String[]{"system", "ipv4", "ipv6"},
                Lang.t("Use system's default behaviour", "Usar o comportamento padrão do sistema"), Lang.t("Prefer IPv4", "Preferir IPv4"), Lang.t("Prefer IPv6", "Preferir IPv6"));
        p.block(Lang.t("Preferred IP version for DNS resolution", "Versão de IP preferida para resolução de DNS"), SettingsPage.Kind.PROJECT,
                Lang.t("Use this setting to choose how Barf Suite prioritizes IP addresses during DNS lookups.",
                       "Use esta configuração para escolher como o Barf Suite prioriza endereços IP nas consultas DNS."),
                () -> { s.set("dns.mode", "system"); r[0].setSelected(true); }, r[0], r[1], r[2]);
        p.block(Lang.t("Hostname resolution overrides", "Substituições de resolução de nomes de host"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to specify mappings of hostnames to IP addresses.",
                       "Use estas configurações para definir mapeamentos de nomes de host para endereços IP."),
                null, new KeyedTable(s, "dns.overrides", new String[]{"Enabled", "Hostname", "IP address"}, 150)
                        .size(360, 150).widths(60, 149, 150));
        return p;
    }

    public static SettingsPage tls(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        JRadioButton[] r = SettingsPage.radios(s, "tls.protocols", "all", new String[]{"all", "default", "custom"},
                Lang.t("Use all supported protocols and ciphers of your Java installation", "Usar todos os protocolos e cifras suportados pela sua instalação Java"),
                Lang.t("Use the default protocols and ciphers of your Java installation", "Usar os protocolos e cifras padrão da sua instalação Java"),
                Lang.t("Use custom protocols and ciphers", "Usar protocolos e cifras personalizados"));
        // The custom lists show only while they are the ones in use.
        JPanel custom = customTls(s);
        // The holder is always there and has no height while they are hidden, so the rows below keep their place.
        JPanel customHolder = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                return custom.isVisible() ? super.getPreferredSize() : new Dimension(0, 0);
            }
        };
        customHolder.setOpaque(false);
        customHolder.add(custom, BorderLayout.CENTER);
        Runnable showCustom = () -> { custom.setVisible(r[2].isSelected()); customHolder.revalidate(); };
        for (JRadioButton b : r) b.addItemListener(e -> showCustom.run());
        showCustom.run();
        p.block(Lang.t("TLS negotiation", "Negociação TLS"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to control the TLS protocols and ciphers that Barf Suite uses when performing TLS negotiation with upstream "
              + "servers. Use these settings with caution, as misconfiguration may break your outgoing TLS connections.",
                       "Use estas configurações para controlar os protocolos e cifras TLS que o Barf Suite usa ao negociar TLS com servidores de upstream. "
              + "Use-as com cautela, pois uma configuração incorreta pode quebrar suas conexões TLS de saída."),
                () -> { SettingsPage.clearPrefix(s, "tls."); r[0].setSelected(true); },
                barfsuite.ui.Sections.caption(Lang.t("TLS trust", "Confiança TLS")),
                SettingsPage.check(s, "tls.verifyUpstream", false, Lang.t("Verify upstream TLS", "Verificar TLS de upstream")),
                barfsuite.ui.Sections.gap(5),
                r[0], r[1], r[2],
                customHolder,
                barfsuite.ui.Sections.gap(5),
                barfsuite.ui.Sections.caption(Lang.t("TLS negotiation workarounds", "Contornos de negociação TLS")),
                SettingsPage.check(s, "tls.unsafeRenegotiation", false, Lang.t("Allow unsafe renegotiation (required for some client certificates)",
                        "Permitir renegociação insegura (necessária para alguns certificados de cliente)")),
                SettingsPage.check(s, "tls.noSessionResume", false, Lang.t("Disable TLS session resume", "Desativar retomada de sessão TLS")));
        KeyedTable clientCerts = new KeyedTable(s, "tls.client.rows",
                new String[]{"Enabled", "Host", "Type", "Alias", "Subject", "Issuer", "Intermediate CA", "Key", "File", "Password"}, 150, "Add", "Remove", "Up", "Down")
                .hide("File").hide("Password").size(672, 150).widths(48, 96, 36, 72, 119, 120, 119, 61);
        clientCerts.adder(() -> addClientCertificate(clientCerts));
        p.block(Lang.t("Client TLS certificates", "Certificados TLS de cliente"), SettingsPage.Kind.BOTH,
                Lang.t("Use these settings to configure the client TLS certificates that Barf Suite will use when a destination host requests one. You can "
              + "configure multiple certificates, and specify the hosts for which each certificate should be used. When a host requests a client "
              + "TLS certificate, Barf Suite uses the first certificate in the list whose host configuration matches the name of the host being contacted.",
                       "Use estas configurações para definir os certificados TLS de cliente que o Barf Suite usará quando um host de destino solicitar um. Você pode "
              + "configurar vários certificados e especificar os hosts para os quais cada certificado deve ser usado. Quando um host solicita um certificado "
              + "TLS de cliente, o Barf Suite usa o primeiro certificado da lista cuja configuração de host corresponde ao nome do host contatado."),
                null,
                SettingsPage.overrideRow(s, "tls.client.overrideProject"),
                clientCerts);
        KeyedTable serverCerts = new KeyedTable(s, "tls.server.rows", new String[]{"Host", "Name", "Issuer", "Certificate"}, 150)
                .hide("Certificate").size(540, 150).widths(150, 190, 198);
        serverCerts.onOpen(row -> showCertificate(serverCerts, row.length > 3 ? row[3] : ""));
        p.restoreMark().block(Lang.t("Server TLS certificates", "Certificados TLS de servidor"), SettingsPage.Kind.PROJECT,
                Lang.t("This panel shows a list of the unique TLS certificates received from web servers. Double-click an item to show the full details of the certificate.",
                       "Este painel mostra a lista dos certificados TLS únicos recebidos de servidores web. Clique duas vezes em um item para ver todos os detalhes do certificado."),
                () -> { s.remove("tls.server.rows"); serverCerts.reload(); },
                serverCerts);
        KeyedTable caCerts = new KeyedTable(s, "tls.ca.rows", new String[]{"Name", "File"}, 150, "Add", "Remove").hide("File").size(360, 150);
        caCerts.adder(() -> {
            JFileChooser fc = new barfsuite.ui.FileChooser();
            fc.setDialogTitle(Lang.t("CA certificate (PEM or DER)", "Certificado CA (PEM ou DER)"));
            if (fc.showOpenDialog(caCerts) != JFileChooser.APPROVE_OPTION) return null;
            java.io.File f = fc.getSelectedFile();
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                java.security.cert.X509Certificate x = (java.security.cert.X509Certificate)
                        java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(in);
                return new String[] { barfsuite.core.NetworkConfig.commonName(x.getSubjectX500Principal().getName()), f.getAbsolutePath() };
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(caCerts, Ui.failure("The file is not a certificate", "O arquivo não é um certificado", ex), Lang.t("Custom CA certificates", "Certificados CA personalizados"), JOptionPane.ERROR_MESSAGE);
                return null;
            }
        });
        p.block(Lang.t("Custom CA certificates", "Certificados CA personalizados"), SettingsPage.Kind.USER,
                Lang.t("Additional certificate authorities to trust when verifying upstream TLS.",
                       "Autoridades certificadoras adicionais em quem confiar ao verificar TLS de upstream."),
                null, caCerts);
        p.block(Lang.t("Java TLS settings", "Configurações TLS do Java"), SettingsPage.Kind.USER,
                Lang.t("Low-level settings for the Java runtime TLS stack. Both require a restart to take effect.",
                       "Configurações de baixo nível da pilha TLS do runtime Java. Ambas exigem reinício para ter efeito."),
                () -> { s.setBool("tls.java.unblockAlgorithms", true); s.setBool("tls.java.disableSni", false); },
                SettingsPage.check(s, "tls.java.unblockAlgorithms", true, Lang.t("Enable algorithms blocked by Java security policy (requires restart)",
                        "Ativar algoritmos bloqueados pela política de segurança do Java (requer reinício)")),
                SettingsPage.check(s, "tls.java.disableSni", false, Lang.t("Disable Java SNI extension (requires restart)",
                        "Desativar a extensão SNI do Java (requer reinício)")));
        return p;
    }

    /** The protocol and cipher lists of "Use custom protocols and ciphers": a tick for each one in use. */
    private static JPanel customTls(Settings s) {
        String[][] supported = barfsuite.core.NetworkConfig.supported();
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        p.setOpaque(false);
        p.setBorder(Ui.pad(4, 22, 0, 0));
        String[] keys = { "tls.custom.protocols", "tls.custom.ciphers" }, heads = { Lang.t("Protocol", "Protocolo"), Lang.t("Cipher", "Cifra") };
        int[] widths = { 200, 430 };
        for (int k = 0; k < 2; k++) {
            final String key = keys[k];
            final String[] names = supported[k];
            // Nothing chosen yet means everything: the list starts from what "all" would use.
            java.util.Set<String> chosen = new java.util.LinkedHashSet<>();
            String saved = s.get(key, "");
            if (saved.isBlank()) chosen.addAll(java.util.Arrays.asList(names));
            else for (String n : saved.split(",")) chosen.add(n.trim());
            final boolean[] on = new boolean[names.length];
            for (int i = 0; i < names.length; i++) on[i] = chosen.contains(names[i]);
            final String head = heads[k];
            javax.swing.table.AbstractTableModel m = new javax.swing.table.AbstractTableModel() {
                public int getRowCount() { return names.length; }
                public int getColumnCount() { return 2; }
                public String getColumnName(int c) { return c == 0 ? Lang.t("Enabled", "Ativado") : head; }
                public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
                public boolean isCellEditable(int r, int c) { return c == 0; }
                public Object getValueAt(int r, int c) { return c == 0 ? (Object) on[r] : names[r]; }
                public void setValueAt(Object v, int r, int c) {
                    on[r] = Boolean.TRUE.equals(v);
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < names.length; i++) if (on[i]) sb.append(sb.length() > 0 ? "," : "").append(names[i]);
                    s.set(key, sb.toString());
                }
            };
            JTable t = new JTable(m);
            Ui.styleTable(t);
            Ui.exactWidths(t, 60, widths[k] - 62);
            JScrollPane sp = Ui.scroll(t);
            sp.setPreferredSize(new Dimension(widths[k], 150));
            sp.setMaximumSize(new Dimension(widths[k], 150));
            p.add(sp);
            if (k == 0) p.add(Box.createHorizontalStrut(10));
        }
        p.add(Box.createHorizontalGlue());
        return p;
    }

    /** Ask for a PKCS#12 file, its password and the host it is for, and read the certificate out of it. */
    private static String[] addClientCertificate(JComponent parent) {
        JTextField host = Ui.field("", 24), file = Ui.field("", 24);
        JPasswordField password = Ui.passwordField("");
        password.setFont(Ui.PLAIN);
        JButton pick = Ui.button(Lang.t("Select file ...", "Escolher arquivo ..."));
        pick.addActionListener(e -> {
            JFileChooser fc = new barfsuite.ui.FileChooser();
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("PKCS#12 (*.p12, *.pfx)", "p12", "pfx"));
            if (fc.showOpenDialog(pick) == JFileChooser.APPROVE_OPTION) file.setText(fc.getSelectedFile().getAbsolutePath());
        });
        JPanel form = Ui.vbox(Ui.label(Lang.t("Destination host (leave blank for any host; * matches any sequence of characters):",
                "Host de destino (deixe em branco para qualquer host; * corresponde a qualquer sequência de caracteres):")), host,
                Box.createVerticalStrut(8), Ui.label(Lang.t("Certificate file (PKCS#12):", "Arquivo do certificado (PKCS#12):")), Ui.row(file, pick),
                Box.createVerticalStrut(8), Ui.label(Lang.t("Password:", "Senha:")), password);
        form.setBorder(Ui.pad(10, 10, 10, 10));
        while (true) {
            if (JOptionPane.showConfirmDialog(parent, form, Lang.t("Client TLS certificate", "Certificado TLS de cliente"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
            String pw = new String(password.getPassword());
            try {
                String[] d = barfsuite.core.NetworkConfig.describeClientCertificate(file.getText().strip(), pw);
                return new String[] { "true", host.getText().strip(), "PKCS12", d[0], d[1], d[2], d[3], d[4], file.getText().strip(), pw };
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(parent, Ui.failure("The certificate could not be read", "Não foi possível ler o certificado", ex), Lang.t("Client TLS certificate", "Certificado TLS de cliente"), JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    /** The full details of a server certificate, from its stored encoding. */
    private static void showCertificate(JComponent parent, String base64) {
        String text;
        try {
            java.security.cert.X509Certificate x = (java.security.cert.X509Certificate) java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(base64)));
            StringBuilder sb = new StringBuilder();
            sb.append(Lang.t("Subject:", "Assunto:")).append("      ").append(x.getSubjectX500Principal().getName()).append('\n');
            sb.append(Lang.t("Issuer:", "Emissor:")).append("       ").append(x.getIssuerX500Principal().getName()).append('\n');
            sb.append(Lang.t("Serial:", "Série:")).append("       ").append(x.getSerialNumber().toString(16)).append('\n');
            sb.append(Lang.t("Valid from:", "Válido de:")).append("   ").append(x.getNotBefore()).append('\n');
            sb.append(Lang.t("Valid to:", "Válido até:")).append("     ").append(x.getNotAfter()).append('\n');
            sb.append(Lang.t("Signature:", "Assinatura:")).append("    ").append(x.getSigAlgName()).append('\n');
            sb.append(Lang.t("Public key:", "Chave pública:")).append("   ").append(x.getPublicKey().getAlgorithm()).append('\n');
            if (x.getSubjectAlternativeNames() != null) sb.append(Lang.t("Alt names:", "Nomes alternativos:")).append("    ").append(x.getSubjectAlternativeNames()).append('\n');
            byte[] sha = java.security.MessageDigest.getInstance("SHA-256").digest(x.getEncoded());
            StringBuilder fp = new StringBuilder();
            for (byte b : sha) fp.append(fp.length() > 0 ? ":" : "").append(String.format("%02X", b));
            sb.append("SHA-256:      ").append(fp).append('\n');
            text = sb.toString();
        } catch (Exception e) {
            text = Ui.failureLogged("The certificate could not be read", "Não foi possível ler o certificado", e);
        }
        JTextArea area = new JTextArea(text, 12, 80);
        area.setEditable(false);
        area.setFont(Ui.MONO);
        JOptionPane.showMessageDialog(parent, Ui.scroll(area), Lang.t("Server TLS certificate", "Certificado TLS de servidor"), JOptionPane.PLAIN_MESSAGE);
    }

    public static SettingsPage http(SuiteContext ctx) {
        Settings s = ctx.settings();
        SettingsPage p = new SettingsPage();
        p.block(Lang.t("Allowed redirect types", "Tipos de redirecionamento permitidos"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to control the redirection types that Barf Suite uses in situations where it is configured to follow redirections.",
                       "Use estas configurações para controlar os tipos de redirecionamento que o Barf Suite usa quando está configurado para seguir redirecionamentos."),
                () -> SettingsPage.clearPrefix(s, "http.redirect."),
                barfsuite.ui.Sections.text(Lang.t("When following redirections, understand the following types:",
                        "Ao seguir redirecionamentos, entender os seguintes tipos:")),
                barfsuite.ui.Sections.gap(5),
                SettingsPage.check(s, "http.redirect.3xx", true, Lang.t("3xx status code with Location header", "Código de status 3xx com cabeçalho Location")),
                SettingsPage.check(s, "http.redirect.refreshHeader", true, Lang.t("Refresh header", "Cabeçalho Refresh")),
                SettingsPage.check(s, "http.redirect.metaRefresh", true, Lang.t("Meta refresh tag", "Tag meta refresh")),
                SettingsPage.check(s, "http.redirect.javascript", false, Lang.t("JavaScript-driven", "Controlado por JavaScript")),
                SettingsPage.check(s, "http.redirect.anyLocation", false, Lang.t("Any status code with Location header", "Qualquer código de status com cabeçalho Location")));
        // The same tables as the target scope, over the URLs whose responses do not end.
        barfsuite.ui.ScopeEditor streaming = new barfsuite.ui.ScopeEditor(ctx, ctx.streamingScope(), "http.streaming.advanced", true);
        // Named, so the page can take the listener back when the Settings window closes.
        SuiteContext.ScopeListener scopeSaver = ctx::saveDropScope;
        ctx.addScopeListener(scopeSaver);
        p.onClose(() -> ctx.removeScopeListener(scopeSaver));
        p.block(Lang.t("Streaming responses", "Respostas de streaming"), SettingsPage.Kind.PROJECT,
                Lang.t("Use these settings to specify which URLs return \"streaming\" responses, which do not terminate.",
                       "Use estas configurações para definir quais URLs retornam respostas de \"streaming\", que não terminam."),
                () -> { SettingsPage.clearPrefix(s, "http.streaming."); streaming.refresh(); },
                barfsuite.ui.Sections.text(Lang.t("Barf Suite handles streaming responses differently depending on the tool:\n"
                        + "\u2022 Proxy passes these responses straight through to the client as data is received.\n"
                        + "\u2022 Repeater updates the response panel in real time as data is received. You can set a timeout under Tools > Repeater > Streaming responses timeout.\n"
                        + "\u2022 Other tools ignore streaming responses and close the connection.",
                        "O Barf Suite trata respostas de streaming de forma diferente conforme a ferramenta:\n"
                        + "\u2022 O Proxy repassa essas respostas diretamente ao cliente à medida que os dados chegam.\n"
                        + "\u2022 O Repeater atualiza o painel de resposta em tempo real à medida que os dados chegam. Você pode definir um tempo limite em Ferramentas > Repeater > Tempo limite de respostas de streaming.\n"
                        + "\u2022 As outras ferramentas ignoram respostas de streaming e fecham a conexão."), 1),
                barfsuite.ui.Sections.gap(5),
                streaming,
                barfsuite.ui.Sections.gap(10),
                SettingsPage.check(s, "http.streaming.store", true, Lang.t("Store streaming responses (may result in large temp files)",
                        "Armazenar respostas de streaming (pode gerar arquivos temporários grandes)")),
                SettingsPage.check(s, "http.streaming.stripChunked", true, Lang.t("Strip chunked encoding metadata in streaming responses",
                        "Remover metadados de codificação em blocos (chunked) das respostas de streaming")),
                SettingsPage.check(s, "http.streaming.eventStream", true, "<html>" + Lang.t("Treat responses with the <code>text/event-stream</code> MIME type as streaming",
                        "Tratar respostas com o tipo MIME <code>text/event-stream</code> como streaming") + "</html>"));
        p.block(Lang.t("Status 100 response handling", "Tratamento de respostas de status 100"), SettingsPage.Kind.PROJECT,
                Lang.t("Controls how interim 100 Continue responses are handled.",
                       "Controla como as respostas provisórias 100 Continue são tratadas."),
                () -> { s.setBool("http.100.understand", true); s.setBool("http.100.remove", false); },
                SettingsPage.check(s, "http.100.understand", true, Lang.t("Understand 100 Continue responses", "Entender respostas 100 Continue")),
                SettingsPage.check(s, "http.100.remove", false, Lang.t("Remove 100 Continue headers", "Remover cabeçalhos 100 Continue")));
        p.block("HTTP/1", SettingsPage.Kind.PROJECT, Lang.t("Connection reuse for HTTP/1.", "Reutilização de conexões para HTTP/1."),
                () -> s.setBool("http.keepAlive", false),
                SettingsPage.check(s, "http.keepAlive", false, Lang.t("Use keep-alive for HTTP/1 if the server supports it",
                        "Usar keep-alive para HTTP/1 se o servidor o suportar")));
        p.block("HTTP/2", SettingsPage.Kind.PROJECT, Lang.t("Controls whether the tools use HTTP/2 with servers that offer it over TLS.",
                       "Controla se as ferramentas usam HTTP/2 com servidores que o oferecem sobre TLS."),
                () -> s.setBool("http.http2", true),
                SettingsPage.check(s, "http.http2", true, Lang.t("Default to HTTP/2 if the server supports it",
                        "Usar HTTP/2 por padrão se o servidor o suportar")));
        p.block(Lang.t("Response handling", "Tratamento de respostas"), SettingsPage.Kind.PROJECT,
                Lang.t("Controls how the tools handle response bodies and rendered pages.",
                       "Controla como as ferramentas tratam os corpos de resposta e as páginas renderizadas."),
                () -> { s.setBool("http.unpackGzip", true); s.setBool("render.allowHttp", false); },
                SettingsPage.check(s, "http.unpackGzip", true, Lang.t("Unpack gzip / deflate in responses", "Descomprimir gzip / deflate nas respostas")),
                SettingsPage.check(s, "render.allowHttp", false, Lang.t("Allow the renderer to make HTTP requests (for images, etc.)",
                        "Permitir que o renderizador faça requisições HTTP (para imagens etc.)")));
        return p;
    }
}
