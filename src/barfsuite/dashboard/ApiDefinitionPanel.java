package barfsuite.dashboard;

import barfsuite.spider.Cdp.JsonValue;
import barfsuite.ui.Lang;
import barfsuite.ui.Theme;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDropEvent;
import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * API-only scan, step one: upload an API definition (OpenAPI / Swagger JSON,
 * or a SOAP WSDL) from a URL, with optional auth, or from a file (drag and
 * drop or a chooser). The definition is parsed into endpoints the API details
 * step lists and the scan seeds from.
 */
public final class ApiDefinitionPanel extends JPanel {
    public static final long serialVersionUID = 2899424893739873958L;

    public record Endpoint(String method, String path, String summary) {}
    public record Auth(String type, String name, String value) {}

    private final JTextField url = Ui.field("");
    private final JLabel fileLabel = Ui.label(Lang.t("Drag and drop file", "Arraste e solte o arquivo"));
    private final JLabel status = Ui.label("");
    private final List<Endpoint> endpoints = new ArrayList<>();
    private String source = "";
    private String baseUrl = "";
    private Auth auth;
    private Runnable onChange;

    public ApiDefinitionPanel() {
        super(new BorderLayout());
        setOpaque(false);
        JPanel col = new JPanel();
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        col.setOpaque(false);

        add(col, Ui.note(Lang.t("Upload an API definition (OpenAPI or SOAP WSDL) from a URL or file.",
                "Envie uma definição de API (OpenAPI ou WSDL SOAP) de uma URL ou arquivo.")));
        add(col, Box.createVerticalStrut(14));
        add(col, Ui.bold("Upload from URL", "Enviar de URL"));
        JButton addAuth = Ui.button("Add Auth", "Adicionar autenticação",
                "Credentials used to fetch the definition", "Credenciais usadas para obter a definição");
        JButton upload = Ui.primaryButton("Upload", "Enviar",
                "Fetch and parse the definition", "Obtém e analisa a definição");
        addAuth.addActionListener(e -> {
            Auth a = AddAuthDialog.show(this, auth);
            if (a != null) { auth = a; addAuth.setText(a.type().equals("None")
                    ? Lang.t("Add Auth", "Adicionar autenticação") : Lang.t("Auth: ", "Auth: ") + a.type()); }
        });
        upload.addActionListener(e -> fetch());
        add(col, Ui.row(url, addAuth, upload));
        add(col, Box.createVerticalStrut(10));
        JLabel or = Ui.label("Or", "Ou");
        or.setForeground(Theme.MUTED);
        add(col, or);
        add(col, Box.createVerticalStrut(10));
        add(col, Ui.bold("Upload from file", "Enviar de arquivo"));

        JPanel drop = new JPanel(new GridBagLayout());
        drop.setBackground(Theme.SURFACE);
        drop.setBorder(BorderFactory.createDashedBorder(Theme.BORDER, 6, 4));
        drop.setPreferredSize(new Dimension(Ui.em(520), Ui.em(120)));
        drop.setMaximumSize(new Dimension(Ui.em(520), Ui.em(120)));
        fileLabel.setForeground(Theme.MUTED);
        drop.add(fileLabel, new GridBagConstraints());
        drop.setDropTarget(new DropTarget() {
            @Override public synchronized void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    Object data = e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (data instanceof List<?> files && !files.isEmpty() && files.get(0) instanceof File f) loadFile(f);
                } catch (Exception ex) {
                    barfsuite.core.Debug.error("dropped definition read failed", ex);
                    status.setText(Lang.t("The dropped file could not be read.", "Não foi possível ler o arquivo arrastado."));
                }
            }
        });
        add(col, drop);
        add(col, Box.createVerticalStrut(8));
        JButton pick = Ui.button("Upload file", "Enviar arquivo",
                "Choose a definition file", "Escolhe um arquivo de definição");
        pick.addActionListener(e -> {
            JFileChooser fc = new barfsuite.ui.FileChooser();
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) loadFile(fc.getSelectedFile());
        });
        add(col, pick);
        add(col, Box.createVerticalStrut(10));
        status.setForeground(Theme.MUTED);
        add(col, status);
        add(col, BorderLayout.NORTH);
    }

    private static void add(JPanel col, Component c) {
        if (c instanceof JComponent jc) {
            jc.setAlignmentX(Component.LEFT_ALIGNMENT);
            if (jc instanceof JTextArea ta) Ui.sizeNote(ta, 560);
        }
        col.add(c);
    }

    public void onChange(Runnable r) { this.onChange = r; }
    public List<Endpoint> endpoints() { return new ArrayList<>(endpoints); }
    public String source() { return source; }
    public String baseUrl() { return baseUrl; }
    public Auth auth() { return auth; }

    /** Seed URLs for the scan: one per endpoint, under the definition's base URL. */
    public List<String> seedUrls() {
        List<String> out = new ArrayList<>();
        String base = baseUrl.isEmpty() ? guessBase() : baseUrl;
        if (base.isEmpty()) return out;
        for (Endpoint e : endpoints) {
            String p = e.path().startsWith("/") ? e.path() : "/" + e.path();
            String u = base.endsWith("/") ? base.substring(0, base.length() - 1) + p : base + p;
            if (!out.contains(u)) out.add(u);
        }
        if (out.isEmpty()) out.add(base);
        return out;
    }

    private String guessBase() {
        try {
            URI u = URI.create(url.getText().strip());
            if (u.getHost() != null) return u.getScheme() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (Exception ignore) { }
        return "";
    }

    private void fetch() {
        String u = url.getText().strip();
        if (u.isEmpty()) { status.setText(Lang.t("Enter the URL of the definition.", "Informe a URL da definição.")); return; }
        status.setText(Lang.t("Fetching ", "Obtendo ") + u + "...");
        new Thread(() -> {
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(u)).GET();
                if (auth != null) switch (auth.type()) {
                    case "Basic" -> b.header("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString((auth.name() + ":" + auth.value()).getBytes()));
                    case "Bearer" -> b.header("Authorization", "Bearer " + auth.value());
                    case "API key header" -> b.header(auth.name(), auth.value());
                    default -> { }
                }
                HttpResponse<String> r = HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
                String body = r.body();
                SwingUtilities.invokeLater(() -> parse(body, u));
            } catch (Exception e) {
                barfsuite.core.Debug.error("definition fetch failed", e);
                SwingUtilities.invokeLater(() -> status.setText(Lang.t(
                        "The definition could not be fetched. Check the URL and the connection.",
                        "Não foi possível obter a definição. Verifique a URL e a conexão.")));
            }
        }, "api-definition-fetch").start();
    }

    private void loadFile(File f) {
        try {
            fileLabel.setText(f.getName());
            parse(Files.readString(f.toPath()), f.getName());
        } catch (Exception e) {
            barfsuite.core.Debug.error("definition file read failed", e);
            status.setText(Lang.t("The file could not be read: ", "Não foi possível ler o arquivo: ") + f.getName());
        }
    }

    /**
     * OpenAPI 3 / Swagger 2 JSON, or a WSDL: pull out the operations. The state
     * commits only once the parse has succeeded: a failed or unrecognized
     * definition leaves the previous endpoints, base URL and source in place,
     * so the wizard's details pane stays coherent with what this panel reports.
     */
    private void parse(String text, String from) {
        List<Endpoint> found = new ArrayList<>();
        String base = "";
        String t = text.strip();
        try {
            if (t.startsWith("{")) {
                JsonValue root = JsonValue.parse(t);
                JsonValue servers = root.get("servers");
                if (servers != null && servers.isArray() && !servers.asArray().isEmpty()) {
                    JsonValue s0 = servers.at(0).get("url");
                    if (s0 != null && s0.isString()) base = s0.asString();
                }
                JsonValue host = root.get("host");
                if (base.isEmpty() && host != null && host.isString()) {
                    JsonValue schemes = root.get("schemes");
                    String scheme = schemes != null && schemes.isArray() && !schemes.asArray().isEmpty() ? schemes.at(0).asString() : "https";
                    JsonValue bp = root.get("basePath");
                    base = scheme + "://" + host.asString() + (bp != null && bp.isString() ? bp.asString() : "");
                }
                JsonValue paths = root.get("paths");
                if (paths != null && paths.isObject()) {
                    for (String p : paths.keys()) {
                        JsonValue item = paths.get(p);
                        if (item == null || !item.isObject()) continue;
                        for (String m : item.keys()) {
                            String mu = m.toUpperCase();
                            if (!List.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE").contains(mu)) continue;
                            JsonValue op = item.get(m);
                            JsonValue sum = op == null ? null : op.get("summary");
                            found.add(new Endpoint(mu, p, sum != null && sum.isString() ? sum.asString() : ""));
                        }
                    }
                }
                if (base.isEmpty() && from.startsWith("http")) base = guessBase();
            } else if (t.contains("<definitions") || t.contains("wsdl:definitions") || t.contains("<description")) {
                Matcher loc = Pattern.compile("location=\"([^\"]+)\"").matcher(t);
                if (loc.find()) base = loc.group(1);
                Matcher op = Pattern.compile("<(?:wsdl:)?operation\\s+name=\"([^\"]+)\"").matcher(t);
                java.util.Set<String> seen = new java.util.LinkedHashSet<>();
                while (op.find()) seen.add(op.group(1));
                for (String n : seen) found.add(new Endpoint("POST", "", n));
            } else {
                status.setText(Lang.t("Unrecognized definition: expected OpenAPI/Swagger JSON or a WSDL.",
                        "Definição não reconhecida: esperado JSON OpenAPI/Swagger ou um WSDL."));
                return;
            }
        } catch (Exception e) {
            barfsuite.core.Debug.error("definition parse failed", e);
            status.setText(Lang.t("The definition could not be parsed. Check that it is a valid OpenAPI/Swagger JSON or a WSDL.",
                    "Não foi possível analisar a definição. Verifique se é um JSON OpenAPI/Swagger ou um WSDL válidos."));
            return;
        }
        endpoints.clear();
        endpoints.addAll(found);
        baseUrl = base;
        source = from;
        status.setText(Lang.t(endpoints.size() + " endpoint(s) found in " + from + (baseUrl.isEmpty() ? "" : "  (base " + baseUrl + ")"),
                endpoints.size() + " endpoint(s) encontrados em " + from + (baseUrl.isEmpty() ? "" : "  (base " + baseUrl + ")")));
        if (onChange != null) onChange.run();
    }

    /** The "Add Auth" dialog: how to authenticate when fetching the definition. */
    static final class AddAuthDialog {
        static Auth show(Component parent, Auth current) {
            JComboBox<String> type = Ui.combo(new String[]{"None", "Basic", "Bearer", "API key header"});
            JTextField name = Ui.field(current == null ? "" : current.name());
            JPasswordField value = Ui.passwordField(current == null ? "" : current.value());
            value.setFont(Ui.PLAIN);
            JLabel nameLabel = Ui.label(Lang.t("Username:", "Usuário:"));
            JLabel valueLabel = Ui.label(Lang.t("Password:", "Senha:"));
            if (current != null) type.setSelectedItem(current.type());
            Runnable sync = () -> {
                String ty = String.valueOf(type.getSelectedItem());
                nameLabel.setText(switch (ty) { case "API key header" -> Lang.t("Header name:", "Nome do header:"); case "Basic" -> Lang.t("Username:", "Usuário:"); default -> ""; });
                valueLabel.setText(switch (ty) { case "Bearer" -> Lang.t("Token:", "Token:"); case "API key header" -> Lang.t("Key:", "Chave:"); default -> Lang.t("Password:", "Senha:"); });
                name.setEnabled(ty.equals("Basic") || ty.equals("API key header"));
                value.setEnabled(!ty.equals("None"));
            };
            type.addActionListener(e -> sync.run());
            sync.run();
            // The three inputs are one width and keep it: a grid falls back to an input's
            // smallest size, a few pixels, if the window is even slightly short of room.
            Dimension box = new Dimension(Ui.em(260), Math.max(name.getPreferredSize().height, type.getPreferredSize().height));
            for (JComponent in : new JComponent[] {type, name, value}) { in.setPreferredSize(box); in.setMinimumSize(box); }
            JPanel form = Ui.form(Lang.t("Auth type:", "Tipo de autenticação:"), type,
                    nameLabel, name, valueLabel, value);
            int ok = JOptionPane.showConfirmDialog(parent, form, Lang.t("Add Auth", "Adicionar autenticação"),
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) return null;
            return new Auth(String.valueOf(type.getSelectedItem()), name.getText().strip(), new String(value.getPassword()));
        }
    }
}
