package barfsuite.intruder;

import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Payload processing and payload encoding, laid out as the reference draws
 * them: an ordered list of rules with Add / Edit / Remove / Up / Down beside
 * it, then a separate encoding block.
 *
 * <p>{@link #process} runs a payload through each enabled rule in order and
 * then applies the encoding. A rule that drops the payload returns null, which
 * takes it out of the attack.
 */
public class PayloadProcessor extends JPanel {
    public static final long serialVersionUID = -8265265687163544881L;

    /** The case options shared with the case-substitution generator. */
    static final String[] CASE_OPTIONS = {
            "do not modify", "to lower case", "to upper case", "to Propername", "to ProperName"
    };

    /** Hex digits for the encoding hot paths: a table lookup, not String.format per byte. */
    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();
    private static final char[] HEX_LOWER = "0123456789abcdef".toCharArray();

    /** What a rule does. The label is what the table shows. */
    enum Kind {
        CASE(barfsuite.ui.Lang.t("Change case", "Alterar caixa")),
        MATCH_REPLACE(barfsuite.ui.Lang.t("Match/replace", "Correspondência/substituição")),
        PREFIX(barfsuite.ui.Lang.t("Add prefix", "Adicionar prefixo")),
        SUFFIX(barfsuite.ui.Lang.t("Add suffix", "Adicionar sufixo")),
        SKIP(barfsuite.ui.Lang.t("Skip if matches regex", "Pular se corresponder à expressão regular")),
        URL_ENCODE_ALL(barfsuite.ui.Lang.t("URL-encode all characters", "Codificar todos os caracteres em URL")),
        URL_DECODE(barfsuite.ui.Lang.t("URL-decode", "Decodificar URL")),
        BASE64_ENCODE(barfsuite.ui.Lang.t("Base64-encode", "Codificar em Base64")),
        BASE64_DECODE(barfsuite.ui.Lang.t("Base64-decode", "Decodificar Base64")),
        HASH(barfsuite.ui.Lang.t("Hash", "Hash"));

        final String label;
        Kind(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** One processing step: its kind, whether it runs, and its parameters. */
    static final class Rule {
        boolean enabled = true;
        Kind kind;
        String a = "";          // regex, prefix, suffix, hash algorithm, or case option
        String b = "";          // replacement
        boolean all = true;     // replace every match rather than the first

        // The compiled form of a for the regex rules, kept between payloads:
        // recompiling per payload dominated attacks with thousands of them.
        // Cached against the string it came from, so a changed a rebuilds.
        private String compiledFrom;
        private Pattern compiled;

        Rule(Kind kind) { this.kind = kind; }

        /** {@code a} as a compiled pattern, or null when it is not a valid regex. */
        Pattern regex() {
            if (compiled == null || !java.util.Objects.equals(compiledFrom, a)) {
                compiled = null;
                compiledFrom = null;
                try { compiled = Pattern.compile(a); compiledFrom = a; }
                catch (Exception e) { /* an invalid regex matches nothing, as before */ }
            }
            return compiled;
        }

        /** How the rule reads in the table. */
        String describe() {
            return switch (kind) {
                case CASE          -> barfsuite.ui.Lang.t("Change case: ", "Alterar caixa: ") + a;
                case MATCH_REPLACE -> barfsuite.ui.Lang.t("Match/replace: \"", "Correspondência/substituição: \"") + a + "\" -> \"" + b + "\"";
                case PREFIX        -> barfsuite.ui.Lang.t("Add prefix: ", "Adicionar prefixo: ") + a;
                case SUFFIX        -> barfsuite.ui.Lang.t("Add suffix: ", "Adicionar sufixo: ") + a;
                case SKIP          -> barfsuite.ui.Lang.t("Skip if matches: ", "Pular se corresponder: ") + a;
                case HASH          -> "Hash: " + a;
                default            -> kind.label;
            };
        }
    }

    private final List<Rule> rules = new ArrayList<>();
    private final RuleModel model = new RuleModel();
    private final JTable table = new JTable(model);

    private final JCheckBox encodeOn = Ui.check("URL-encode these characters:", "Codificar em URL estes caracteres:", true);
    private final JTextField urlChars = Ui.field(".\\=<>?+&*;:\"{}|^`#");

    public PayloadProcessor() {
        super(new BorderLayout());
        setOpaque(false);

        Ui.styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        int enabledWidth = Ui.fontGrowth() > 0 ? 102 : 114;   // each as measured
        table.getColumnModel().getColumn(0).setMinWidth(enabledWidth);
        table.getColumnModel().getColumn(0).setMaxWidth(enabledWidth);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        // The Enabled title carries a tick box that switches every rule at once.
        table.getColumnModel().getColumn(0).setHeaderRenderer(new EnabledHeader());
        table.getTableHeader().addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (table.columnAtPoint(e.getPoint()) != 0 || rules.isEmpty()) return;
                boolean on = !allEnabled();
                for (Rule r : rules) r.enabled = on;
                model.fireTableDataChanged();
                table.getTableHeader().repaint();
            }
        });
        JScrollPane sp = Ui.scroll(table);
        sp.setPreferredSize(new Dimension(200, 150));

        JButton add    = Ui.button(barfsuite.ui.Lang.t("Add", "Adicionar"), barfsuite.ui.Lang.t("Add a processing rule", "Adiciona uma regra de processamento"));
        JButton edit   = Ui.button(barfsuite.ui.Lang.t("Edit", "Editar"), barfsuite.ui.Lang.t("Edit the selected rule", "Edita a regra selecionada"));
        JButton remove = Ui.button(barfsuite.ui.Lang.t("Remove", "Remover"), barfsuite.ui.Lang.t("Delete the selected rule", "Exclui a regra selecionada"));
        JButton up     = Ui.button(barfsuite.ui.Lang.t("Up", "Acima"), barfsuite.ui.Lang.t("Run the selected rule earlier", "Executa a regra selecionada antes"));
        JButton down   = Ui.button(barfsuite.ui.Lang.t("Down", "Abaixo"), barfsuite.ui.Lang.t("Run the selected rule later", "Executa a regra selecionada depois"));
        add.addActionListener(e -> {
            Rule r = RuleDialog.show(this, null);
            if (r != null) { rules.add(r); model.fireTableDataChanged(); }
        });
        edit.addActionListener(e -> {
            int i = table.getSelectedRow();
            if (i < 0) return;
            Rule r = RuleDialog.show(this, rules.get(i));
            if (r != null) { rules.set(i, r); model.fireTableRowsUpdated(i, i); }
        });
        remove.addActionListener(e -> {
            int i = table.getSelectedRow();
            if (i >= 0) { rules.remove(i); model.fireTableDataChanged(); }
        });
        up.addActionListener(e -> move(-1));
        down.addActionListener(e -> move(1));

        JPanel rulesRow = new JPanel(new BorderLayout(5, 0));
        rulesRow.setOpaque(false);
        rulesRow.add(Ui.buttonColumn(add, edit, remove, up, down), BorderLayout.WEST);
        rulesRow.add(sp, BorderLayout.CENTER);

        // The check box stands in for the row's label, so it and the field sit
        // on one line and the field keeps its own height.
        JPanel encoding = new JPanel(new BorderLayout());
        encoding.setOpaque(false);
        encoding.add(Ui.form(encodeOn, urlChars), BorderLayout.NORTH);

        add(barfsuite.ui.Sections.column(0,
                barfsuite.ui.Sections.fill(Ui.section(barfsuite.ui.Lang.t("Payload processing", "Processamento de payload"),
                        barfsuite.ui.Lang.t("You can define rules to perform various processing tasks on each payload "
                      + "before it is used.",
                           "Você pode definir regras para executar várias tarefas de processamento em cada payload "
                      + "antes de ele ser usado."), rulesRow)),
                barfsuite.ui.Sections.fill(Ui.section(barfsuite.ui.Lang.t("Payload encoding", "Codificação de payload"),
                        barfsuite.ui.Lang.t("This setting can be used to URL-encode selected characters within the final "
                      + "payload, for safe transmission within HTTP requests.",
                           "Esta configuração pode ser usada para codificar em URL caracteres selecionados dentro do "
                      + "payload final, para transmissão segura em solicitações HTTP."), encoding))), BorderLayout.CENTER);
    }

    private boolean allEnabled() {
        if (rules.isEmpty()) return false;
        for (Rule r : rules) if (!r.enabled) return false;
        return true;
    }

    /** The Enabled column's title: a tick box, then the word. */
    private final class EnabledHeader extends JCheckBox implements javax.swing.table.TableCellRenderer {
    public static final long serialVersionUID = 5135282724681082509L;
        EnabledHeader() {
            super(barfsuite.ui.Lang.t("Enabled", "Habilitado"));
            setFont(Ui.PLAIN);
            setOpaque(true);
            setBackground(barfsuite.ui.Theme.HEADER);
            setIconTextGap(11);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 1, barfsuite.ui.Theme.BORDER), BorderFactory.createEmptyBorder(4, 8, 4, 0)));
            setBorderPainted(true);
        }
        @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int column) {
            setSelected(allEnabled());
            return this;
        }
    }

    private void move(int delta) {
        int i = table.getSelectedRow();
        int to = i + delta;
        if (i < 0 || to < 0 || to >= rules.size()) return;
        rules.add(to, rules.remove(i));
        model.fireTableDataChanged();
        table.setRowSelectionInterval(to, to);
    }

    /** Enabled / Rule, as the reference labels the two columns. */
    private final class RuleModel extends AbstractTableModel {
    public static final long serialVersionUID = 428311161330634586L;
        private final String[] cols = {barfsuite.ui.Lang.t("Enabled", "Habilitado"), barfsuite.ui.Lang.t("Rule", "Regra")};
        @Override public int getRowCount() { return rules.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int r, int c) { return c == 0; }
        @Override public void setValueAt(Object v, int r, int c) {
            if (c == 0) { rules.get(r).enabled = Boolean.TRUE.equals(v); fireTableRowsUpdated(r, r); }
        }
        @Override public Object getValueAt(int r, int c) {
            Rule rule = rules.get(r);
            return c == 0 ? rule.enabled : rule.describe();
        }
    }

    // ---- running the chain --------------------------------------------------

    /** The processed payload, or null when a rule drops it. */
    public String process(String payload) {
        String s = payload;
        for (Rule r : rules) {
            if (!r.enabled) continue;
            s = apply(r, s);
            if (s == null) return null;
        }
        return encodeOn.isSelected() ? urlEncode(s, urlChars.getText()) : s;
    }

    /** The payload after its rules but before the URL-encoding of the request; null when a rule drops it. */
    public String processPlain(String payload) {
        String s = payload;
        for (Rule r : rules) {
            if (!r.enabled) continue;
            s = apply(r, s);
            if (s == null) return null;
        }
        return s;
    }

    private static String apply(Rule r, String s) {
        switch (r.kind) {
            case CASE: {
                int mode = java.util.Arrays.asList(CASE_OPTIONS).indexOf(r.a);
                return applyCase(s, Math.max(0, mode));
            }
            case MATCH_REPLACE: {
                if (r.a.isEmpty()) return s;
                Pattern p = r.regex();
                if (p == null) return s;
                Matcher m = p.matcher(s);
                String with = Matcher.quoteReplacement(r.b);
                return r.all ? m.replaceAll(with) : m.replaceFirst(with);
            }
            case PREFIX: return r.a + s;
            case SUFFIX: return s + r.a;
            case SKIP: {
                if (r.a.isEmpty()) return s;
                Pattern p = r.regex();
                return p != null && p.matcher(s).find() ? null : s;
            }
            case URL_ENCODE_ALL: return urlEncodeAll(s);
            case URL_DECODE:     return urlDecode(s);
            case BASE64_ENCODE:  return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.ISO_8859_1));
            case BASE64_DECODE:  return b64Decode(s);
            case HASH:           return hash(s, r.a);
            default: return s;
        }
    }

    static String urlEncode(String s, String chars) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (chars.indexOf(c) >= 0) out.append('%').append(HEX_UPPER[c & 0xFF]);
            else out.append(c);
        }
        return out.toString();
    }

    private static String urlEncodeAll(String s) {
        StringBuilder out = new StringBuilder(s.length() * 3);
        for (byte b : s.getBytes(StandardCharsets.ISO_8859_1)) out.append('%').append(HEX_UPPER[b & 0xFF]);
        return out.toString();
    }

    private static String hash(String s, String algorithm) {
        try {
            MessageDigest md = MessageDigest.getInstance(algorithm == null || algorithm.isEmpty() ? "MD5" : algorithm);
            byte[] d = md.digest(s.getBytes(StandardCharsets.ISO_8859_1));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(HEX_LOWER[(b >> 4) & 0xF]).append(HEX_LOWER[b & 0xF]);
            return sb.toString();
        } catch (Exception e) {
            return s;
        }
    }

    static boolean skips(String payload, String regex) {
        if (regex == null || regex.isEmpty()) return false;
        try { return Pattern.compile(regex).matcher(payload).find(); }
        catch (Exception e) { return false; }
    }

    static String urlDecode(String s) {
        try { return java.net.URLDecoder.decode(s, StandardCharsets.ISO_8859_1); }
        catch (Exception e) { return s; }
    }

    static String b64Decode(String s) {
        try { return new String(Base64.getDecoder().decode(s), StandardCharsets.ISO_8859_1); }
        catch (Exception e) { return s; }
    }

    /** Apply one of {@link #CASE_OPTIONS} by index. */
    static String applyCase(String s, int mode) {
        // Locale.ROOT throughout: the default locale's rules would corrupt
        // payloads (a Turkish locale turns "i" into "İ" on upper-casing, and a
        // payload is bytes with a meaning, not prose for the reader).
        return switch (mode) {
            case 1 -> s.toLowerCase(Locale.ROOT);
            case 2 -> s.toUpperCase(Locale.ROOT);
            case 3 -> properName(s);       // Propername: first letter only
            case 4 -> properCase(s);       // ProperName: each word
            default -> s;
        };
    }

    private static String properName(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String properCase(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean startOfWord = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                out.append(startOfWord ? Character.toUpperCase(c) : Character.toLowerCase(c));
                startOfWord = false;
            } else {
                out.append(c);
                startOfWord = true;
            }
        }
        return out.toString();
    }

    /** Add / edit one rule: pick the kind, then fill in what it needs. */
    private static final class RuleDialog {
        static Rule show(Component parent, Rule existing) {
            JComboBox<Kind> kind = Ui.combo(Kind.values());
            JTextField a = Ui.field("");
            JTextField b = Ui.field("");
            JCheckBox all = Ui.check("Replace all", "Substituir todas as ocorrências", true);
            JComboBox<String> caseCombo = Ui.combo(CASE_OPTIONS);
            JComboBox<String> hashAlgo = Ui.combo(new String[]{"MD5", "SHA-1", "SHA-256", "SHA-384", "SHA-512"});
            if (existing != null) {
                kind.setSelectedItem(existing.kind);
                a.setText(existing.a);
                b.setText(existing.b);
                all.setSelected(existing.all);
                caseCombo.setSelectedItem(existing.a);
                hashAlgo.setSelectedItem(existing.a);
            }

            JPanel fields = new JPanel(new CardLayout());
            fields.setOpaque(false);
            fields.add(new JPanel(), "none");
            fields.add(Ui.form(barfsuite.ui.Lang.t("Case:", "Caixa:"), Ui.natural(caseCombo)), "case");
            fields.add(Ui.form(barfsuite.ui.Lang.t("Match regex:", "Expressão regular:"), a, barfsuite.ui.Lang.t("Replace with:", "Substituir por:"), b, "", all), "replace");
            fields.add(Ui.form(barfsuite.ui.Lang.t("Text:", "Texto:"), a), "text");
            fields.add(Ui.form(barfsuite.ui.Lang.t("Regex:", "Expressão regular:"), a), "regex");
            fields.add(Ui.form(barfsuite.ui.Lang.t("Algorithm:", "Algoritmo:"), Ui.natural(hashAlgo)), "hash");

            Runnable showCard = () -> {
                Kind k = (Kind) kind.getSelectedItem();
                String card = switch (k == null ? Kind.CASE : k) {
                    case CASE -> "case";
                    case MATCH_REPLACE -> "replace";
                    case PREFIX, SUFFIX -> "text";
                    case SKIP -> "regex";
                    case HASH -> "hash";
                    default -> "none";
                };
                ((CardLayout) fields.getLayout()).show(fields, card);
            };
            kind.addActionListener(e -> showCard.run());
            showCard.run();

            JPanel body = new JPanel(new BorderLayout(0, 8));
            body.setOpaque(false);
            body.add(Ui.form(barfsuite.ui.Lang.t("Rule type:", "Tipo de regra:"), Ui.natural(kind)), BorderLayout.NORTH);
            body.add(fields, BorderLayout.CENTER);

            int ok = JOptionPane.showConfirmDialog(parent, body,
                    existing == null ? barfsuite.ui.Lang.t("Add payload processing rule", "Adicionar regra de processamento de payload") : barfsuite.ui.Lang.t("Edit payload processing rule", "Editar regra de processamento de payload"),
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) return null;

            Kind k = (Kind) kind.getSelectedItem();
            Rule r = new Rule(k == null ? Kind.CASE : k);
            r.enabled = existing == null || existing.enabled;
            r.b = b.getText();
            r.all = all.isSelected();
            r.a = switch (r.kind) {
                case CASE -> String.valueOf(caseCombo.getSelectedItem());
                case HASH -> String.valueOf(hashAlgo.getSelectedItem());
                default -> a.getText();
            };
            return r;
        }
    }
}
