package barfsuite.proxy;

import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;

/**
 * The filter popup for a history or site-map table.
 *
 * <p>This is the thorough half of the search. It gathers every structural filter
 * and the full-text search term into one dialog, the way the commercial tool's
 * filter settings do, so the bar beside the table stays a one-line summary and
 * the quick box beside it stays a fast URL search.
 *
 * <p>The dialog edits the live {@link HistoryFilter} and calls back on apply, so
 * the table re-filters immediately. Revert puts the controls back to the
 * filter as it was when the dialog opened.
 */
public final class FilterDialog extends JDialog {
    public static final long serialVersionUID = -7475568969802307853L;

    private final HistoryFilter f;
    private final HistoryFilter opened;   // the filter as it was on opening, for Revert
    private final Runnable onApply;
    private final boolean siteMap;

    private final JCheckBox inScope, hasResp, notFound, params;
    private final JCheckBox html, script, xml, json, css, images, otherText, otherBinary;
    private final JCheckBox s2, s3, s4, s5;
    private final JCheckBox extOnlyOn, extHideOn;
    private final JTextField extOnly, extHide;
    private final JCheckBox notes, highlighted, emptyFolders;
    private final JTextField term;
    private final JCheckBox regex, caseSensitive, negative;

    /**
     * Further groups of tick boxes a table can add beside the usual ones, such
     * as the Organizer's "Filter by tool" and "Filter by status": a group's
     * title, then each box's label and whether it is ticked. Apply writes the
     * boxes back into the same maps.
     */
    private final java.util.Map<String, java.util.Map<String, Boolean>> groups;
    private final java.util.Map<String, java.util.Map<String, Boolean>> groupsOpened = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, java.util.Map<String, JCheckBox>> groupBoxes = new java.util.LinkedHashMap<>();

    /**
     * @param siteMap true for the site map, which offers "hide not-found items"
     *                and "hide empty folders"; false for a history table, which
     *                offers "hide items without responses" instead.
     */
    public FilterDialog(Window owner, String title, HistoryFilter filter, boolean siteMap, Runnable onApply) {
        this(owner, title, filter, siteMap, null, onApply);
    }

    public FilterDialog(Window owner, String title, HistoryFilter filter, boolean siteMap,
                        java.util.Map<String, java.util.Map<String, Boolean>> groups, Runnable onApply) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        this.groups = groups == null ? new java.util.LinkedHashMap<>() : groups;
        for (var g : this.groups.entrySet()) {
            groupsOpened.put(g.getKey(), new java.util.LinkedHashMap<>(g.getValue()));
            java.util.Map<String, JCheckBox> boxes = new java.util.LinkedHashMap<>();
            for (var b : g.getValue().entrySet()) boxes.put(b.getKey(), Ui.check(b.getKey(), b.getValue()));
            groupBoxes.put(g.getKey(), boxes);
        }
        // Dispose on the window-manager close too, not only the buttons.
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        this.f = filter;
        this.opened = filter.copy();
        this.onApply = onApply;
        this.siteMap = siteMap;

        inScope = Ui.check("Show only in-scope items", "Mostrar apenas itens no escopo", f.inScopeOnly);
        // The same test under the name each place gives it: the site map speaks of requested items.
        hasResp = Ui.check(siteMap ? "Show only requested items" : "Hide items without responses",
                siteMap ? "Mostrar apenas itens solicitados" : "Ocultar itens sem respostas", f.hideWithoutResponses);
        notFound = Ui.check("Hide not-found items", "Ocultar itens não encontrados", f.hideNotFound);
        params  = Ui.check("Show only parameterised requests", "Mostrar apenas solicitações parametrizadas", f.parameterisedOnly);

        html = Ui.check("HTML", "HTML", f.showHtml);
        script = Ui.check("Script", "Script", f.showScript);
        xml = Ui.check("XML", "XML", f.showXml);
        json = Ui.check("JSON", "JSON", f.showJson);
        css = Ui.check("CSS", "CSS", f.showCss);
        images = Ui.check("Images", "Imagens", f.showImages);
        otherText = Ui.check("Other text", "Outro texto", f.showOtherText);
        otherBinary = Ui.check("Other binary", "Outro binário", f.showOtherBinary);

        s2 = Ui.check("2xx  [success]", "2xx  [sucesso]", f.show2xx);
        s3 = Ui.check("3xx  [redirection]", "3xx  [redirecionamento]", f.show3xx);
        s4 = Ui.check("4xx  [request error]", "4xx  [erro de requisição]", f.show4xx);
        s5 = Ui.check("5xx  [server error]", "5xx  [erro de servidor]", f.show5xx);

        extOnlyOn = Ui.check("Show only:", "Mostrar apenas:", f.extShowOnlyOn);
        extHideOn = Ui.check("Hide:", "Ocultar:", f.extHideOn);
        extOnly = Ui.field(f.extShowOnly);
        extHide = Ui.field(f.extHide);

        notes = Ui.check("Show only items with notes", "Mostrar apenas itens com notas", f.notesOnly);
        highlighted = Ui.check("Show only highlighted items", "Mostrar apenas itens destacados", f.highlightedOnly);
        emptyFolders = Ui.check("Hide empty folders", "Ocultar pastas vazias", f.hideEmptyFolders);

        term = Ui.field(f.searchTerm);
        regex = Ui.check("Regex", "Regex", f.searchRegex);
        caseSensitive = Ui.check("Case sensitive", "Diferenciar maiúsculas", f.searchCaseSensitive);
        negative = Ui.check("Negative search", "Pesquisa negativa", f.searchNegative);

        setContentPane(build());
        pack();
        setLocationRelativeTo(owner);
    }

    private JComponent build() {
        JPanel grid = new JPanel(new GridBagLayout());
        grid.setBorder(Ui.pad(12, 12, 6, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, 0, 0, 12);
        c.anchor = GridBagConstraints.NORTHWEST;
        c.fill = GridBagConstraints.BOTH;
        c.gridy = 0;

        c.gridx = 0; grid.add(section(Lang.t("Filter by request type", "Filtrar por tipo de requisição"),
                siteMap ? stack(inScope, hasResp, params, notFound) : stack(inScope, hasResp, params)), c);
        c.gridx = 1; grid.add(section(Lang.t("Filter by MIME type", "Filtrar por tipo MIME"),
                two(html, otherText, script, images, xml, json, css, otherBinary)), c);
        c.gridx = 2; grid.add(section(Lang.t("Filter by status code", "Filtrar por código de status"), stack(s2, s3, s4, s5)), c);
        if (siteMap) { c.gridx = 3; grid.add(section(Lang.t("Folders", "Pastas"), stack(emptyFolders)), c); }
        // A table's own groups take the column at the right: the first above, the second below.
        java.util.List<String> extra = new java.util.ArrayList<>(groupBoxes.keySet());
        if (!extra.isEmpty()) {
            c.gridx = 3;
            grid.add(section(extra.get(0), two(groupBoxes.get(extra.get(0)).values().toArray(new JComponent[0]))), c);
        }

        c.gridy = 1; c.insets = new Insets(10, 0, 0, 12);
        c.gridx = 0; grid.add(section(Lang.t("Filter by search term", "Filtrar por termo de pesquisa"),
                stack(term, row(regex), row(caseSensitive, negative))), c);
        c.gridx = 1; grid.add(section(Lang.t("Filter by file extension", "Filtrar por extensão de arquivo"),
                Ui.form(extOnlyOn, extOnly, extHideOn, extHide)), c);
        c.gridx = 2; c.gridwidth = siteMap ? 2 : 1;
        grid.add(section(Lang.t("Filter by annotation", "Filtrar por anotação"), stack(notes, highlighted)), c);
        c.gridwidth = 1;
        if (extra.size() > 1) {
            c.gridx = 3;
            grid.add(section(extra.get(1), two(groupBoxes.get(extra.get(1)).values().toArray(new JComponent[0]))), c);
        }

        JButton showAll = Ui.button("Show all", "Mostrar tudo",
                "Show all items and clear all filters", "Mostra todos os itens e limpa todos os filtros");
        JButton hideAll = Ui.button("Hide all", "Ocultar tudo",
                "Hide all content types", "Oculta todos os tipos de conteúdo");
        JButton revert = Ui.button("Revert changes", "Reverter alterações",
                "Restore the settings in effect when the dialog opened", "Restaura as configurações em vigor quando o diálogo foi aberto");
        JButton apply = Ui.button(Lang.t("Apply", "Aplicar"));
        JButton applyClose = Ui.primaryButton("Apply & close", "Aplicar e fechar",
                "Apply the filter and close", "Aplica o filtro e fecha");
        JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        showAll.addActionListener(e -> { load(cleared()); setGroups(null, true); });
        hideAll.addActionListener(e -> setAllMime(false));
        revert.addActionListener(e -> { load(opened); setGroups(groupsOpened, false); });
        apply.addActionListener(e -> commit());
        applyClose.addActionListener(e -> { commit(); dispose(); });
        cancel.addActionListener(e -> dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        buttons.add(showAll); buttons.add(hideAll); buttons.add(revert);
        buttons.add(Box.createHorizontalStrut(16));
        buttons.add(cancel); buttons.add(apply); buttons.add(applyClose);

        JPanel root = new JPanel(new BorderLayout());
        root.add(grid, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(applyClose);
        // Escape drops the filter changes and closes, as Cancel does.
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        return root;
    }

    private HistoryFilter cleared() {
        HistoryFilter c = f.copy();
        c.showAll();
        return c;
    }

    /** Set a table's own boxes: from saved values, or all to one value. */
    private void setGroups(java.util.Map<String, java.util.Map<String, Boolean>> from, boolean all) {
        for (var g : groupBoxes.entrySet())
            for (var b : g.getValue().entrySet())
                b.getValue().setSelected(from == null ? all : from.get(g.getKey()).getOrDefault(b.getKey(), true));
    }

    private void setAllMime(boolean on) {
        for (JCheckBox b : new JCheckBox[]{html, script, xml, json, css, images, otherText, otherBinary})
            b.setSelected(on);
    }

    /** Put a filter's values into the controls. */
    private void load(HistoryFilter o) {
        inScope.setSelected(o.inScopeOnly); hasResp.setSelected(o.hideWithoutResponses);
        notFound.setSelected(o.hideNotFound); params.setSelected(o.parameterisedOnly);
        html.setSelected(o.showHtml); script.setSelected(o.showScript);
        xml.setSelected(o.showXml); json.setSelected(o.showJson);
        css.setSelected(o.showCss); images.setSelected(o.showImages);
        otherText.setSelected(o.showOtherText); otherBinary.setSelected(o.showOtherBinary);
        s2.setSelected(o.show2xx); s3.setSelected(o.show3xx); s4.setSelected(o.show4xx); s5.setSelected(o.show5xx);
        extOnlyOn.setSelected(o.extShowOnlyOn); extHideOn.setSelected(o.extHideOn);
        extOnly.setText(o.extShowOnly); extHide.setText(o.extHide);
        notes.setSelected(o.notesOnly); highlighted.setSelected(o.highlightedOnly);
        emptyFolders.setSelected(o.hideEmptyFolders);
        term.setText(o.searchTerm); regex.setSelected(o.searchRegex);
        caseSensitive.setSelected(o.searchCaseSensitive); negative.setSelected(o.searchNegative);
    }

    private void commit() {
        f.inScopeOnly = inScope.isSelected();
        f.hideWithoutResponses = hasResp.isSelected();
        f.hideNotFound = notFound.isSelected();
        f.parameterisedOnly = params.isSelected();
        f.showHtml = html.isSelected(); f.showScript = script.isSelected();
        f.showXml = xml.isSelected(); f.showJson = json.isSelected();
        f.showCss = css.isSelected(); f.showImages = images.isSelected();
        f.showOtherText = otherText.isSelected(); f.showOtherBinary = otherBinary.isSelected();
        f.show2xx = s2.isSelected(); f.show3xx = s3.isSelected();
        f.show4xx = s4.isSelected(); f.show5xx = s5.isSelected();
        f.extShowOnlyOn = extOnlyOn.isSelected();
        f.extHideOn = extHideOn.isSelected();
        f.extShowOnly = extOnly.getText().trim();
        f.extHide = extHide.getText().trim();
        f.notesOnly = notes.isSelected();
        f.highlightedOnly = highlighted.isSelected();
        f.hideEmptyFolders = emptyFolders.isSelected();
        f.searchTerm = term.getText();
        f.searchRegex = regex.isSelected();
        f.searchCaseSensitive = caseSensitive.isSelected();
        f.searchNegative = negative.isSelected();
        for (var g : groupBoxes.entrySet())
            for (var b : g.getValue().entrySet()) groups.get(g.getKey()).put(b.getKey(), b.getValue().isSelected());
        if (onApply != null) onApply.run();
    }

    // ---- small layout helpers ----------------------------------------------

    private static JComponent section(String title, JComponent body) {
        JPanel p = new JPanel(new BorderLayout());
        TitledBorder tb = new TitledBorder(title);
        tb.setTitleFont(Ui.PLAIN);
        p.setBorder(tb);
        body.setBorder(Ui.pad(4, 6, 6, 6));
        p.add(body, BorderLayout.CENTER);
        return p;
    }

    private static JComponent stack(JComponent... parts) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        for (JComponent c : parts) { c.setAlignmentX(Component.LEFT_ALIGNMENT); p.add(c); }
        return p;
    }

    private static JComponent two(JComponent... parts) {
        JPanel p = new JPanel(new GridLayout(0, 2, 10, 0));
        for (JComponent c : parts) p.add(c);
        return p;
    }

    private static JComponent row(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (JComponent c : parts) p.add(c);
        return p;
    }
}
