package barfsuite.target;

import barfsuite.core.*;
import barfsuite.ui.*;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.tree.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** The target tool: a site map tree and the suite-wide scope editor. */
public class TargetTool implements ToolModule {

    private SuiteContext ctx;
    private SiteMap siteMap = new SiteMap();
    /** The tool's site map (agent bridge). */
    public SiteMap siteMap() { return siteMap; }
    private JTree tree;
    private DefaultTreeModel treeModel;
    private final java.util.Map<SiteMap.Node, DefaultMutableTreeNode> treeNodes = new java.util.IdentityHashMap<>();
    private ItemsModel itemsModel;
    private JTable itemsTable;
    // One filter for the tree and the contents table, as the reference has it.
    private final barfsuite.proxy.HistoryFilter itemsFilter = barfsuite.proxy.HistoryFilter.siteMapDefaults();
    private JButton itemsFilterButton;
    private boolean crawlPathsView;
    private MessageEditor reqView, respView;
    private barfsuite.ui.MessagePair pair;
    private JTree issuesTree;
    private DefaultTreeModel issuesTreeModel;
    private javax.swing.JEditorPane issueAdvisory;
    private JTextArea pathToIssue;
    private IssueLogModel issueLogModel;
    private MessageEditor issueReq, issueResp;
    // The issues tree is rebuilt only while the site map is on screen: off it,
    // the tick costs one check and coming back catches up at once (onShown).
    private final barfsuite.ui.Coalescer issuesRefresh =
            new barfsuite.ui.Coalescer(250, () -> { if (isShown()) refreshIssues(); });
    private SiteMap.Node selectedNode;
    private java.util.List<SiteMap.Node> selectedNodes = new java.util.ArrayList<>();
    /** Tree syncs a hidden site map let slide, taken the moment it comes back. */
    private boolean treeDirty;
    // Cards over the site map page and the issues pane: a friendly empty state until there is something to show.
    private JPanel mapCards;
    private JPanel issueCards;

    public TargetTool() {}

    @Override public String name() { return "target"; }
    @Override public boolean alwaysTabbed() { return true; }

    /** True while the site map's tree is on screen (its tab in front, window shown). */
    private boolean isShown() { return tree != null && tree.isShowing(); }

    /** Sync the tree when it is on screen; remember the need for when it comes back. */
    private void syncTreeIfShown() {
        if (isShown()) { treeDirty = false; syncTree(); }
        else treeDirty = true;
    }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        // The listeners are kept in fields so a secondary site map window
        // (newWindow) can withdraw them from the context when its frame is
        // disposed; the primary keeps them for the tab's whole life, as before.
        siteMapListener = new SuiteContext.SiteMapListener() {
            @Override public void siteMapChanged(LogEntry e) {
                // Coalesce: queue the entry and sync the tree once per tick, so a
                // burst of traffic (or a crawl) costs one tree sync, not one each.
                pendingEntries.add(e);
                SwingUtilities.invokeLater(() -> { if (!syncTimer.isRunning()) syncTimer.start(); });
            }
            @Override public void siteMapSeen(LogEntry e) {
                SwingUtilities.invokeLater(() -> { if (siteMap.addLinked(e)) syncTreeIfShown(); });
            }
            @Override public void siteMapReloaded(List<LogEntry> all) {
                pendingEntries.clear();
                SwingUtilities.invokeLater(() -> reloadSiteMap(all));
            }
        };
        ctx.addSiteMapListener(siteMapListener);
        // refreshIssues walks every issue, sorts them and rebuilds the tree.
        // Doing that once per finding is what made a scan with a thousand
        // findings stop the window answering; a coalescer makes a burst cost
        // one rebuild, and a hidden site map none at all.
        issueListener = new SuiteContext.IssueListener() {
            @Override public void issueAdded(Issue i) { issuesRefresh.request(); }
            @Override public void issuesReloaded()    { issuesRefresh.request(); }
        };
        ctx.addIssueListener(issueListener);
        // "Show only in-scope items" depends on the scope, so a scope edit
        // re-filters the tree and the table.
        scopeListener = () -> SwingUtilities.invokeLater(() -> {
            if (itemsFilter.inScopeOnly) {
                if (isShown()) applyItemsFilter();
                else treeDirty = true;   // a scope edit refilters the whole tree; wait for the tab
            }
            else if (tree != null) tree.repaint();   // in-scope and muted icons
        });
        ctx.addScopeListener(scopeListener);
    }

    /** The context listeners {@link #init} registered, held for {@link #detach}. */
    private SuiteContext.SiteMapListener siteMapListener;
    private SuiteContext.IssueListener issueListener;
    private SuiteContext.ScopeListener scopeListener;

    /**
     * Withdraw the context listeners a site map registered. The secondary
     * window calls it when its frame is disposed: left in place, every closed
     * window would keep queueing bursts into its sync timer and link hunt for
     * the rest of the session.
     */
    private void detach() {
        if (siteMapListener != null) ctx.removeSiteMapListener(siteMapListener);
        if (issueListener != null) ctx.removeIssueListener(issueListener);
        if (scopeListener != null) ctx.removeScopeListener(scopeListener);
        siteMapListener = null;
        issueListener = null;
        scopeListener = null;
    }

    // ---- tree filtering -----------------------------------------------------

    /**
     * Whether a site map node is shown under the current filter. A leaf shows
     * when its own exchange passes; a folder shows when anything beneath it
     * passes, or, with "hide empty folders" off, when its own URL is not
     * filtered out by scope.
     */
    private boolean nodeVisible(SiteMap.Node n) {
        if (itemsFilter.isEverything() && !itemsFilter.hideEmptyFolders) return true;
        if (n.entry != null && itemsFilter.test(n.entry)) return true;
        for (LogEntry e : n.entries()) if (itemsFilter.test(e)) return true;
        if (n.entry != null) return false;   // a requested item that is filtered out
        if (itemsFilter.hideEmptyFolders) return false;
        return !itemsFilter.inScopeOnly || n.service == null
                || ctx.scope().isInScope(n.service, n.isHost ? "/" : n.path);
    }

    /** Rebuild the whole tree under the current filter, keeping what was expanded and selected. */
    private void rebuildTree() {
        if (treeModel == null || tree == null) return;
        java.util.Set<SiteMap.Node> expanded = new java.util.HashSet<>();
        for (int i = 0; i < tree.getRowCount(); i++) {
            TreePath p = tree.getPathForRow(i);
            if (tree.isExpanded(p) && ((DefaultMutableTreeNode) p.getLastPathComponent()).getUserObject() instanceof SiteMap.Node n)
                expanded.add(n);
        }
        java.util.List<SiteMap.Node> wasSelected = new ArrayList<>(selectedNodes == null ? List.of() : selectedNodes);
        DefaultMutableTreeNode rootTn = (DefaultMutableTreeNode) treeModel.getRoot();
        rootTn.removeAllChildren();
        treeNodes.clear();
        treeNodes.put(siteMap.root(), rootTn);
        buildTree(siteMap.root(), rootTn);
        treeModel.reload();
        tree.expandPath(new TreePath(rootTn));
        for (SiteMap.Node n : expanded) {
            DefaultMutableTreeNode tn = treeNodes.get(n);
            if (tn != null) tree.expandPath(new TreePath(tn.getPath()));
        }
        java.util.List<TreePath> reselect = new ArrayList<>();
        for (SiteMap.Node n : wasSelected) {
            DefaultMutableTreeNode tn = treeNodes.get(n);
            if (tn != null) reselect.add(new TreePath(tn.getPath()));
        }
        if (!reselect.isEmpty()) tree.setSelectionPaths(reselect.toArray(new TreePath[0]));
        else if (tree.getRowCount() > 0) tree.setSelectionRow(0);
        else { selectedNodes = new ArrayList<>(); selectedNode = null; itemsModel.setEntries(List.of()); refreshIssues(); }
        syncMapCard();
    }

    /** Entries recorded since the last tree sync, drained by {@link #syncTimer}. */
    private final java.util.concurrent.ConcurrentLinkedQueue<LogEntry> pendingEntries =
            new java.util.concurrent.ConcurrentLinkedQueue<>();

    /**
     * Fires once per burst of traffic: adds every queued entry and keeps the
     * crawl's tally on the event thread, then hands the bodies to the link
     * hunt in the background. The tree is synced once, and only while the site
     * map is on screen.
     */
    private final javax.swing.Timer syncTimer = new javax.swing.Timer(120, e -> {
        LogEntry le;
        boolean any = false;
        List<LogEntry> batch = new ArrayList<>();
        while ((le = pendingEntries.poll()) != null) {
            siteMap.add(le);
            tallyCrawl(le);
            batch.add(le);
            any = true;
        }
        if (any) {
            syncTreeIfShown();
            huntLinks(batch, !this.secondary, null);
        }
        if (pendingEntries.isEmpty()) ((javax.swing.Timer) e.getSource()).stop();
    });

    /**
     * Rebuild the site map and its tree from a restored history in one pass:
     * every node is created up front and the model is reloaded once, instead of
     * a tree sync per entry, which made opening a large project take minutes.
     * The links the bodies hold are hunted in the background, in one pass, and
     * join the map as they are found; the tree takes them at the next sync.
     */
    private void reloadSiteMap(List<LogEntry> all) {
        siteMap.clear();
        for (LogEntry e : all) siteMap.add(e);
        buildTreeNow();
        huntLinks(all, false, this::syncTreeIfShown);
    }

    /** Build the tree from the map as it stands, once, keeping nothing selected. */
    private void buildTreeNow() {
        if (treeModel == null || tree == null) return;
        DefaultMutableTreeNode rootTn = (DefaultMutableTreeNode) treeModel.getRoot();
        rootTn.removeAllChildren();
        treeNodes.clear();
        treeNodes.put(siteMap.root(), rootTn);
        buildTree(siteMap.root(), rootTn);
        selectedNodes = new ArrayList<>();
        selectedNode = null;
        treeModel.reload();
        tree.expandPath(new TreePath(rootTn));
        if (tree.getRowCount() > 0) tree.setSelectionRow(0);
        refreshIssues();
        syncMapCard();
    }

    /**
     * The live passive crawl: add the same-site links in an HTML response to
     * the site map as items that have not been requested. Nothing is sent.
     * {@code report} is false when replaying a restored history, which should
     * rebuild the map without logging every link a second time.
     */
    /** True when everything at or under a node was seen and not requested. */
    private boolean onlySeen(SiteMap.Node n) {
        List<LogEntry> all = n.entries();
        if (all.isEmpty()) return false;
        for (LogEntry e : all) if (!siteMap.isLinked(e)) return false;
        return true;
    }

    /** List a link to another site in the map, under that site, as an item that was seen and never requested. */
    private void linkElsewhere(String link) {
        barfsuite.core.HttpService other = barfsuite.core.HttpService.parse(link);
        if (other == null) return;
        String path = LinkFinder.pathOn(other.url(), link);
        if (path == null) path = "/";
        int hash = path.indexOf('#');
        if (hash >= 0) path = path.substring(0, hash);
        if (path.isEmpty()) path = "/";
        String hostHeader = other.host() + (other.defaultPort() ? "" : ":" + other.port());
        siteMap.addLinked(new LogEntry("link", other, new barfsuite.core.HttpMessage(
                ("GET " + path + " HTTP/1.1\r\nHost: " + hostHeader + "\r\n\r\n")
                        .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1))));
    }

    /** The crawl's tally for one response, on the event thread (the link hunt runs in the background). */
    private void tallyCrawl(LogEntry e) {
        if (!PassiveCrawl.enabled() || e.service() == null || e.response() == null || secondary) return;
        PassiveCrawl.responseProcessed(e);
    }

    // ---- the link hunt: one background worker, results on the event thread --

    /** One job: the entries to hunt, whether the crawl may report, and what to run once its links are in. */
    private record LinkJob(List<LogEntry> entries, boolean report, Runnable done) {}

    /** One entry's links as the worker found them. */
    private record FoundLinks(LogEntry e, List<String> links) {}

    /** Batches waiting to be parsed, drained by the worker. Guarded by itself. */
    private final java.util.List<LinkJob> linkJobs = new ArrayList<>();
    private boolean linkParsing;
    private final java.util.concurrent.ExecutorService linkWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "sitemap-link-hunt");
                t.setDaemon(true);
                return t;
            });

    /**
     * The live passive crawl: the links in an HTML response join the site map
     * as items that have not been requested. Nothing is sent. Parsing the
     * bodies - the dear part - runs on one background worker; a batch that
     * lands while another is parsed joins the one queued job, so a burst of
     * traffic never queues a pile of jobs. The links come back to the event
     * thread, where they join the map and the tree.
     */
    private void huntLinks(List<LogEntry> entries, boolean report, Runnable done) {
        if (entries.isEmpty() || !PassiveCrawl.enabled()) {
            if (done != null) done.run();
            return;
        }
        synchronized (linkJobs) {
            linkJobs.add(new LinkJob(entries, report, done));
            if (linkParsing) return;
            linkParsing = true;
        }
        linkWorker.execute(this::drainLinkJobs);
    }

    /** The worker: parse the queued batches off the event thread, then hand the links back. */
    private void drainLinkJobs() {
        for (;;) {
            List<LinkJob> jobs;
            synchronized (linkJobs) {
                if (linkJobs.isEmpty()) { linkParsing = false; return; }
                jobs = new ArrayList<>(linkJobs);
                linkJobs.clear();
            }
            List<List<FoundLinks>> parsed = new ArrayList<>(jobs.size());
            for (LinkJob j : jobs) {
                List<FoundLinks> found = new ArrayList<>();
                for (LogEntry e : j.entries()) {
                    List<String> links = linksIn(e);
                    if (!links.isEmpty()) found.add(new FoundLinks(e, links));
                }
                parsed.add(found);
            }
            SwingUtilities.invokeLater(() -> {
                for (int i = 0; i < jobs.size(); i++) {
                    LinkJob j = jobs.get(i);
                    for (FoundLinks f : parsed.get(i)) applyLinks(f.e(), f.links(), j.report());
                    if (j.done() != null) j.done().run();
                }
            });
        }
    }

    /**
     * The links of one response body: none when it is not HTML, has no body, is
     * over the size cap, or will not parse. Pure text work, safe off the event
     * thread.
     */
    static List<String> linksIn(LogEntry e) {
        if (e.service() == null) return List.of();
        String mime = e.mimeType();
        if (mime == null || !mime.toLowerCase(java.util.Locale.ROOT).contains("html")) return List.of();
        byte[] body = e.response() == null ? null : e.response().body();
        if (body == null || body.length == 0 || body.length > LinkFinder.MAX_CHARS) return List.of();
        try {
            return LinkFinder.links(e.url(), new String(body, java.nio.charset.StandardCharsets.ISO_8859_1));
        } catch (RuntimeException ignored) {
            return List.of();   // a response that will not parse adds no links
        }
    }

    /** Put one response's links in the map, on the event thread. */
    private void applyLinks(LogEntry e, List<String> links, boolean report) {
        String origin = e.service().url();
        String hostHeader = e.service().host() + (e.service().defaultPort() ? "" : ":" + e.service().port());
        for (String link : links) {
            String path = LinkFinder.pathOn(origin, link);
            if (path == null) {
                // A link to another site. It is not followed, but it is listed under its own host, as
                // seen and not requested: what an application points at or depends on is part of the map.
                linkElsewhere(link);
                continue;
            }
            LogEntry item = new LogEntry("link", e.service(), new barfsuite.core.HttpMessage(
                    ("GET " + path + " HTTP/1.1\r\nHost: " + hostHeader + "\r\n\r\n")
                            .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
            if (siteMap.addLinked(item) && report) PassiveCrawl.linkAdded(link, e.url(), e.service().host(), path);
        }
    }

    private void buildTree(SiteMap.Node sm, DefaultMutableTreeNode tn) {
        // Crawl paths view drops the folder hierarchy: under each host every
        // requested item hangs directly off the host, labelled by its full
        // path, so the paths that were actually reached read as one list.
        if (crawlPathsView && sm.isHost) {
            java.util.List<SiteMap.Node> leaves = new ArrayList<>();
            collectRequested(sm, leaves);
            for (SiteMap.Node leaf : leaves) {
                if (!nodeVisible(leaf)) continue;
                DefaultMutableTreeNode c = new DefaultMutableTreeNode(leaf);
                treeNodes.put(leaf, c);
                tn.add(c);
            }
            return;
        }
        for (SiteMap.Node child : sm.children.values()) {
            if (!nodeVisible(child)) continue;
            DefaultMutableTreeNode c = new DefaultMutableTreeNode(child);
            treeNodes.put(child, c);
            tn.add(c);
            buildTree(child, c);
        }
    }

    /** Every node at or below {@code n} that stands for a request that was made. */
    private void collectRequested(SiteMap.Node n, java.util.List<SiteMap.Node> out) {
        for (SiteMap.Node c : n.children.values()) {
            if (c.entry != null && !siteMap.isLinked(c.entry)) out.add(c);
            collectRequested(c, out);
        }
    }

    /** The "URL view" / "Crawl paths view" switch above the filter bar. */
    private JComponent buildViewSwitch() {
        return Ui.segmented(i -> { crawlPathsView = i == 1; rebuildTree(); },
                Lang.t("URL view", "Visão de URLs"), Lang.t("Crawl paths view", "Visão de caminhos de crawl"));
    }

    /**
     * The "Path to issue" tab: the chain of requests that led to the finding,
     * or a plain note for a passively detected one, which has no chain.
     */
    private JComponent buildPathToIssue() {
        pathToIssue = Ui.note("");
        pathToIssue.setBorder(Ui.pad(10, 12, 10, 12));
        return Ui.scroll(pathToIssue);
    }

    /** The "Log" tab: when the issue was recorded, by what, and against what path. */
    private JComponent buildIssueLog() {
        issueLogModel = new IssueLogModel();
        JTable t = new JTable(issueLogModel);
        Ui.styleTable(t);
        Ui.distributeWidths(t, 150, 90, 160, 300);
        return Ui.scroll(t);
    }

    /** One row per recorded step for the selected issue. */
    private static final class IssueLogModel extends AbstractTableModel {
    public static final long serialVersionUID = -1701456452204484189L;
        private final String[] cols = {Lang.t("Time", "Hora"), Lang.t("Source", "Origem"),
                Lang.t("Action", "Ação"), Lang.t("Path", "Caminho")};
        private final java.text.DateFormat fmt = new java.text.SimpleDateFormat("HH:mm:ss d MMM yyyy");
        private java.util.List<Object[]> rows = new ArrayList<>();

        void show(Issue i) {
            rows = new ArrayList<>();
            if (i != null) {
                rows.add(new Object[]{fmt.format(new java.util.Date(i.time())), i.source(), Lang.t("Issue recorded", "Issue registrada"), i.path()});
                if (i.request() != null) rows.add(new Object[]{fmt.format(new java.util.Date(i.time())), i.source(), Lang.t("Request sent", "Requisição enviada"), i.request().startLine()});
            }
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Object getValueAt(int r, int c) { return rows.get(r)[c]; }
    }

    @Override public Tab[] tabs() {
        return new Tab[]{
                new Tab(Lang.t("Site map", "Mapa de sites"), buildSiteMap()),
                new Tab(Lang.t("Scope", "Escopo"), buildScope()),
                new Tab(Lang.t("Issues", "Issues"), new IssueDefinitionsPanel(ctx::issues)),
        };
    }

    private JComponent buildSiteMap() {
        DefaultMutableTreeNode rootTn = new DefaultMutableTreeNode(siteMap.root());
        treeNodes.clear();
        treeNodes.put(siteMap.root(), rootTn);
        treeModel = new DefaultTreeModel(rootTn);
        tree = new barfsuite.ui.RowTree(treeModel);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        // Coming back to the site map: catch up the tree a hidden tab let slide,
        // and ask for one issues refresh so the list is current at once.
        tree.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0
                    || !tree.isShowing()) return;
            if (treeDirty) { treeDirty = false; syncTree(); }
            issuesRefresh.request();
        });
        // Hosts carry a padlock (closed for https, open and red for http) and
        // are labelled by host and port, the scheme being what the padlock
        // says; folders and requests get flat icons. Out-of-scope nodes are
        // muted when a scope is set, so the target stands out.
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override public Component getTreeCellRendererComponent(JTree t, Object value,
                    boolean sel, boolean exp, boolean leaf, int row, boolean focus) {
                super.getTreeCellRendererComponent(t, value, sel, exp, leaf, row, focus);
                if (value instanceof DefaultMutableTreeNode tn && tn.getUserObject() instanceof SiteMap.Node n) {
                    boolean muted = !ctx.scope().isEmpty() && n.service != null
                            && !ctx.scope().isInScope(n.service, n.isHost ? "/" : n.path);
                    if (n.isHost && n.service != null) {
                        setText(n.service.host() + (n.service.defaultPort() ? "" : ":" + n.service.port()));
                        setIcon(SiteIcons.host(n.service.secure(), muted));
                    } else {
                        if (crawlPathsView) setText(n.label.startsWith("?") ? n.path + n.label : n.path);
                        // A cog for a request that takes parameters, a folder for a path with pages under it.
                        boolean takes = false, under = false;
                        for (SiteMap.Node child : n.children.values()) { if (child.label.startsWith("?")) takes = true; else under = true; }
                        try { if (n.entry != null && n.entry.hasParameters()) takes = true; } catch (RuntimeException ignore) { }
                        setIcon(crawlPathsView ? SiteIcons.page(muted) : under ? SiteIcons.folder(muted)
                                : takes ? SiteIcons.parameters(muted) : SiteIcons.page(muted));
                    }
                    // An item that was only seen, or a host or folder with nothing under it that was requested.
                    boolean unrequested = n.entry != null ? siteMap.isLinked(n.entry) : onlySeen(n);
                    if (!sel) setForeground(muted || unrequested ? Theme.MUTED : Theme.TEXT);
                }
                return this;
            }
        });

        itemsModel = new ItemsModel();
        itemsTable = new JTable(itemsModel) {
            // An item known only from a link reads in grey until it is requested,
            // and a highlighted row keeps its colour, unless it is the chosen row.
            @Override public Component prepareRenderer(javax.swing.table.TableCellRenderer r, int row, int col) {
                Component c = super.prepareRenderer(r, row, col);
                if (!isRowSelected(row)) {
                    LogEntry e = itemsModel.at(convertRowIndexToModel(row));
                    Color hl = barfsuite.ui.RowHighlights.of(e == null ? "" : e.highlight());
                    if (hl != null) { c.setBackground(hl); c.setForeground(barfsuite.ui.RowHighlights.INK); }
                    else c.setForeground(siteMap.isLinked(e) ? Theme.MUTED : getForeground());
                }
                return c;
            }
        };
        Ui.styleTable(itemsTable);
        // host, method, URL, params, status code, length, MIME type, title, notes, time requested
        Ui.exactWidths(itemsTable, 186, 73, 186, 73, 121, 73, 111, 186, 186, 113);
        Ui.centerCells(itemsTable);
        itemsTable.getColumnModel().getColumn(3).setCellRenderer(new Ui.TickRenderer());

        reqView = new MessageEditor(ctx, MessageEditor.REQUEST, false);
        respView = new MessageEditor(ctx, MessageEditor.RESPONSE, false);

        tree.addTreeSelectionListener(e -> showTreeSelection());
        itemsTable.getSelectionModel().addListSelectionListener(e -> showItem());
        installTreeMenu();
        // The Contents table is a history table, so it carries the same right-click
        // menu (send to the tools, engagement tools, add to scope, copy URL, save).
        new barfsuite.proxy.HistoryContextMenu(ctx, itemsTable, itemsModel::at, null).install();

        itemsFilter.scope = ctx.scope();
        JScrollPane contents = Ui.scroll(itemsTable);
        contents.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER));

        barfsuite.ui.MessagePair detail = new barfsuite.ui.MessagePair(reqView, respView);
        this.pair = detail;
        JSplitPane center = new JSplitPane(JSplitPane.VERTICAL_SPLIT, contents, detail);
        center.setDividerSize(1);
        Ui.balance(center, 0.273);

        JComponent issuesPanel = buildIssuesPanel();

        final JSplitPane rightmost = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, issuesPanel);
        rightmost.setDividerSize(1);
        Ui.balance(rightmost, 0.7);
        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(null);
        treeScroll.getViewport().setBackground(Theme.BG);
        treeScroll.getVerticalScrollBar().setUnitIncrement(16);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeScroll, rightmost);
        split.setDividerSize(1);
        split.setDividerLocation(291 + 23 * Ui.fontGrowth());   // 337 at 13px, as measured

        // A row of the contents table offers what its item offers in the tree.
        itemsTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { pop(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { pop(e); }
            private void pop(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = itemsTable.rowAtPoint(e.getPoint());
                if (row < 0) return;
                if (!itemsTable.isRowSelected(row)) itemsTable.setRowSelectionInterval(row, row);
                LogEntry le = itemsModel.at(itemsTable.convertRowIndexToModel(row));
                SiteMap.Node node = le == null ? null : nodeOf(siteMap.root(), le);
                if (node != null) buildNodeMenu(node).show(itemsTable, e.getX(), e.getY());
            }
        });

        // The contents table's heading carries its layout menu, and with it the
        // choice of showing the issues pane beside the contents or not.
        itemsTable.getTableHeader().addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { pop(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { pop(e); }
            private void pop(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                JPopupMenu m = barfsuite.ui.TableLayoutMenu.build(itemsTable);
                JCheckBoxMenuItem show = new JCheckBoxMenuItem(Lang.t("Show issues pane", "Mostrar painel de issues"), rightmost.getRightComponent() != null);
                show.setFont(Ui.PLAIN);
                show.addActionListener(a -> {
                    if (show.isSelected()) { rightmost.setRightComponent(issuesPanel); rightmost.setDividerSize(1); Ui.balance(rightmost, 0.7); }
                    else { rightmost.setRightComponent(null); rightmost.setDividerSize(0); }
                });
                m.addSeparator();
                m.add(show);
                m.show(e.getComponent(), e.getX(), e.getY());
            }
        });

        // The filter bar spans the tree and the contents, as in the reference,
        // because one filter drives both; above it the view switch, and above
        // that the out-of-scope logging notice when the proxy has stopped
        // recording other sites.
        JPanel top = new JPanel(new BorderLayout());
        top.add(new OutOfScopeBanner(ctx), BorderLayout.NORTH);
        JPanel viewRow = new JPanel(new BorderLayout());
        viewRow.setBorder(Ui.pad(4, 4, 0, 4));
        viewRow.add(buildViewSwitch(), BorderLayout.WEST);
        JPanel stacked = new JPanel(new BorderLayout());
        stacked.add(viewRow, BorderLayout.NORTH);
        stacked.add(buildItemsFilterBar(), BorderLayout.CENTER);
        top.add(stacked, BorderLayout.CENTER);
        JPanel page = new JPanel(new BorderLayout());
        page.add(top, BorderLayout.NORTH);
        // Until traffic has been recorded, the page says so instead of showing empty panes.
        mapCards = new JPanel(new CardLayout());
        mapCards.add(barfsuite.ui.EmptyState.of(
                Lang.t("The site map is empty", "O mapa de sites está vazio"),
                Lang.t("Every host, folder and request the suite records for your targets is drawn here as a tree. "
                        + "Browse the application through the proxy or run a scan to fill it.",
                        "Cada host, pasta e requisição que a suíte registra para os seus alvos é desenhado aqui em árvore. "
                        + "Navegue pela aplicação pelo proxy ou execute um scan para preenchê-lo."),
                barfsuite.ui.EmptyState::openDocs), "empty");
        mapCards.add(split, "map");
        page.add(mapCards, BorderLayout.CENTER);
        applyItemsFilter();
        return page;
    }

    /** Show the site map's page, or its empty state while nothing has been recorded. */
    private void syncMapCard() {
        if (mapCards == null) return;
        ((CardLayout) mapCards.getLayout()).show(mapCards, siteMap.root().children.isEmpty() ? "empty" : "map");
    }

    private JComponent buildIssuesPanel() {
        DefaultMutableTreeNode iroot = new DefaultMutableTreeNode("Issues");
        issuesTreeModel = new DefaultTreeModel(iroot);
        issuesTree = new JTree(issuesTreeModel);
        issuesTree.setRootVisible(false);
        issuesTree.setShowsRootHandles(true);
        issuesTree.setFont(Ui.PLAIN);
        issuesTree.setRowHeight(Ui.tall(18));
        // The same issue badge the lists use, so one finding looks the same
        // whether it is read from the tree or from a table.
        issuesTree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override public Component getTreeCellRendererComponent(JTree t, Object value,
                    boolean sel, boolean exp, boolean leaf, int row, boolean focus) {
                super.getTreeCellRendererComponent(t, value, sel, exp, leaf, row, focus);
                Issue.Severity sev = null;
                Issue.Confidence conf = Issue.Confidence.CERTAIN;
                if (value instanceof DefaultMutableTreeNode n) {
                    Object o = n.getUserObject();
                    if (o instanceof IssueType it) sev = it.severity();
                    else if (o instanceof Issue i) { sev = i.falsePositive() ? Issue.Severity.INFORMATION : i.severity(); conf = i.confidence(); }
                }
                setIcon(sev == null ? null : Ui.issueBadge(sev, conf));
                return this;
            }
        });

        issueAdvisory = new javax.swing.JEditorPane();
        issueAdvisory.setEditable(false);
        issueAdvisory.setEditorKit(Theme.htmlKit());
        issueReq = new MessageEditor(ctx, MessageEditor.REQUEST, false);
        issueResp = new MessageEditor(ctx, MessageEditor.RESPONSE, false);

        issuesTree.addTreeSelectionListener(e -> showIssue());
        barfsuite.ui.Advisory.clickable(issueAdvisory);
        issuesTree.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { pop(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { pop(e); }
            private void pop(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                TreePath at = issuesTree.getPathForLocation(e.getX(), e.getY());
                if (at == null) return;
                if (!issuesTree.isPathSelected(at)) issuesTree.setSelectionPath(at);
                java.util.List<Issue> chosen = new ArrayList<>();
                TreePath[] sel = issuesTree.getSelectionPaths();
                if (sel != null) for (TreePath p : sel) collectIssues((DefaultMutableTreeNode) p.getLastPathComponent(), chosen);
                barfsuite.ui.IssueMenu.show(issuesTree, e.getX(), e.getY(), ctx, chosen);
            }
        });

        JLabel header = Ui.bold(" Issues");
        header.setBorder(Ui.pad(3, 2, 3, 2));
        JPanel top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        // Until a finding has been reported, the pane says so, small to fit its half of the split.
        issueCards = new JPanel(new CardLayout());
        issueCards.add(barfsuite.ui.EmptyState.of(barfsuite.ui.EmptyState.art(0.72), 26,
                Lang.t("No issues yet", "Nenhuma issue ainda"),
                Lang.t("Findings reported by the scans are listed here, grouped by type.",
                        "As findings relatadas pelos scans aparecem aqui, agrupadas por tipo."),
                240, Theme.CONTENT), "empty");
        issueCards.add(Ui.scroll(issuesTree), "tree");
        top.add(issueCards, BorderLayout.CENTER);

        // One tabbed detail pane: Advisory, Request, Response, Path to issue, Log.
        JTabbedPane detailTabs = new JTabbedPane();
        detailTabs.setFont(Ui.PLAIN);
        detailTabs.addTab(Lang.t("Advisory", "Parecer"), Ui.scroll(issueAdvisory));
        detailTabs.addTab(Lang.t("Request", "Requisição"), issueReq);
        detailTabs.addTab(Lang.t("Response", "Resposta"), issueResp);
        detailTabs.addTab(Lang.t("Path to issue", "Caminho para a issue"), buildPathToIssue());
        detailTabs.addTab(Lang.t("Log", "Log"), buildIssueLog());

        JSplitPane panel = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, detailTabs);
        panel.setDividerSize(1);
        Ui.balance(panel, 0.4);
        return panel;
    }

    /**
     * Issues for the selected node's host/path, grouped by type into a tree.
     * Each type expands to its distinct locations (path + parameter); the same
     * location never appears twice, matching how the site map dedups.
     */
    /**
     * Whether {@code path} is {@code prefix} itself or sits in a segment of it:
     * "/admin" holds "/admin/login" and "/admin", not "/admin2". A plain
     * startsWith would cross that segment boundary.
     */
    private static boolean under(String prefix, String path) {
        return path.equals(prefix) || path.startsWith(prefix.endsWith("/") ? prefix : prefix + "/");
    }

    private void refreshIssues() {
        if (issuesTreeModel == null) return;
        // type -> (locationKey -> issue), insertion-ordered and deduped by location.
        java.util.Map<String, java.util.LinkedHashMap<String, Issue>> grouped = new java.util.LinkedHashMap<>();
        // Which issues to show: everything when the root (a node with no service)
        // is selected or nothing is selected, otherwise the union of issues under
        // all the selected host/path nodes. Selecting all sites shows all issues.
        boolean showAll = selectedNodes == null || selectedNodes.isEmpty();
        if (!showAll) {
            for (SiteMap.Node n : selectedNodes) {
                if (n.service == null) { showAll = true; break; }
            }
        }
        java.util.List<Issue> list = new java.util.ArrayList<>();
        if (showAll) {
            list.addAll(ctx.issues());
        } else {
            for (Issue i : ctx.issues()) {
                for (SiteMap.Node n : selectedNodes) {
                    if (n.service == null) continue;
                    if (!i.host().equalsIgnoreCase(n.service.host())) continue;
                    // Segment-bounded, as the multi-selection menu's "under" is:
                    // the /admin folder does not hold /admin2's issues.
                    String prefix = n.isHost ? "" : n.path;
                    if (!prefix.isEmpty() && !under(prefix, i.path())) continue;
                    list.add(i);
                    break;
                }
            }
        }
        list.sort(java.util.Comparator.comparingInt(Issue::rank));
        for (Issue i : list) {
            String locKey = i.host() + "\u0000" + i.path() + "\u0000"
                    + (i.param() == null ? "" : i.param());
            grouped.computeIfAbsent(i.title(), k -> new java.util.LinkedHashMap<>())
                   .putIfAbsent(locKey, i);
        }
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) issuesTreeModel.getRoot();
        root.removeAllChildren();
        for (var typeEntry : grouped.entrySet()) {
            java.util.Collection<Issue> locs = typeEntry.getValue().values();
            // The group's colour is its most severe location; because the list is
            // rank-sorted the first location is the most severe.
            Issue.Severity sev = locs.isEmpty() || locs.iterator().next().falsePositive()
                    ? Issue.Severity.INFORMATION : locs.iterator().next().severity();
            DefaultMutableTreeNode typeNode = new DefaultMutableTreeNode(
                    new IssueType(typeEntry.getKey(), locs.size(), sev));
            for (Issue i : locs) typeNode.add(new DefaultMutableTreeNode(i));
            root.add(typeNode);
        }
        // Remember what was selected so a newly arriving issue does not drag the
        // advisory away from whatever is being read.
        String previouslySelected = selectionKey(issuesTree.getSelectionPath());

        issuesTreeModel.reload();
        if (issueCards != null) ((CardLayout) issueCards.getLayout())
                .show(issueCards, root.getChildCount() == 0 ? "empty" : "tree");

        if (root.getChildCount() > 0) {
            TreePath restore = findByKey(root, previouslySelected);
            if (restore != null) {
                issuesTree.setSelectionPath(restore);
                issuesTree.scrollPathToVisible(restore);
            } else {
                // Select the first issue type so the advisory populates, but leave
                // it closed. The type node already shows everything the advisory
                // needs, so expanding it only to select a child is noise; the
                // locations are there when the tester wants them.
                DefaultMutableTreeNode type0 = (DefaultMutableTreeNode) root.getChildAt(0);
                issuesTree.setSelectionPath(new TreePath(type0.getPath()));
            }
        } else {
            issueAdvisory.setText("");
            issueReq.setMessage(null, new HttpMessage(new byte[0]));
            issueResp.setMessage(null, new HttpMessage(new byte[0]));
            if (pathToIssue != null) pathToIssue.setText("");
            if (issueLogModel != null) issueLogModel.show(null);
        }
    }

    /** Issue-type grouping node: title, a count of distinct locations, severity. */
    private record IssueType(String title, int count, Issue.Severity severity) {
        @Override public String toString() { return title + "  [" + count + "]"; }
    }

    /**
     * The issue a selected node should display.
     *
     * <p>Selecting a leaf shows that location. Selecting the type node shows its
     * first location rather than nothing, so clicking a finding's title is
     * enough to read it. Expanding to pick a specific location stays available
     * but is no longer required to see anything.
     */
    private static Issue issueFor(DefaultMutableTreeNode node) {
        if (node == null) return null;
        if (node.getUserObject() instanceof Issue i) return i;
        if (node.getUserObject() instanceof IssueType && node.getChildCount() > 0) {
            DefaultMutableTreeNode first = (DefaultMutableTreeNode) node.getChildAt(0);
            if (first.getUserObject() instanceof Issue i) return i;
        }
        return null;
    }

    /**
     * A stable identifier for a selected node, used to hold the selection
     * steady while the tree is rebuilt.
     */
    private static String selectionKey(TreePath path) {
        if (path == null) return null;
        Object last = path.getLastPathComponent();
        if (!(last instanceof DefaultMutableTreeNode tn)) return null;
        Object o = tn.getUserObject();
        if (o instanceof Issue i) return "issue\0" + i.dedupeKey();
        if (o instanceof IssueType t) return "type\0" + t.title();
        return null;
    }

    /** Find the rebuilt node matching a remembered selection, or null. */
    private static TreePath findByKey(DefaultMutableTreeNode root, String key) {
        if (key == null) return null;
        for (int t = 0; t < root.getChildCount(); t++) {
            DefaultMutableTreeNode typeNode = (DefaultMutableTreeNode) root.getChildAt(t);
            if (key.equals(selectionKey(new TreePath(typeNode.getPath())))) {
                return new TreePath(typeNode.getPath());
            }
            for (int c = 0; c < typeNode.getChildCount(); c++) {
                DefaultMutableTreeNode leaf = (DefaultMutableTreeNode) typeNode.getChildAt(c);
                if (key.equals(selectionKey(new TreePath(leaf.getPath())))) {
                    return new TreePath(leaf.getPath());
                }
            }
        }
        return null;
    }

    /** The findings a node of the issues tree stands for: itself, or every one under its type. */
    private static void collectIssues(DefaultMutableTreeNode tn, java.util.List<Issue> out) {
        if (tn.getUserObject() instanceof Issue i) { if (!out.contains(i)) out.add(i); return; }
        for (int c = 0; c < tn.getChildCount(); c++) collectIssues((DefaultMutableTreeNode) tn.getChildAt(c), out);
    }

    private void showIssue() {
        TreePath path = issuesTree.getSelectionPath();
        if (path == null) return;
        DefaultMutableTreeNode tn = (DefaultMutableTreeNode) path.getLastPathComponent();
        Issue i = issueFor(tn);
        if (i == null) return;
        issueAdvisory.setText(barfsuite.ui.Advisory.render(i));
        issueAdvisory.setCaretPosition(0);
        issueReq.setMessage(i.service(),
                i.request() == null ? new HttpMessage(new byte[0]) : i.request().copy());
        issueResp.setMessage(i.service(),
                i.response() == null ? new HttpMessage(new byte[0]) : i.response().copy(), i.request());
        // Auto-highlight the evidence (the matched text) in the request and
        // response, so the relevant part is obvious.
        barfsuite.ui.IssueMenu.markEvidence(i, issueReq, issueResp);
        if (pathToIssue != null) {
            pathToIssue.setText(i.request() == null
                    ? Lang.t("No path available\n\nThis is a passively detected issue. No modified requests were "
                      + "sent to detect it, so there is no request chain to display.",
                            "Nenhum caminho disponível\n\nEsta é uma issue detectada passivamente. Nenhuma requisição "
                            + "modificada foi enviada para detectá-la, então não há cadeia de requisições a exibir.")
                    : Lang.t("The issue was detected in this request:\n\n",
                            "A issue foi detectada nesta requisição:\n\n") + i.request().startLine()
                      + "\n\nHost: " + (i.service() == null ? i.host() : i.service().url())
                      + (i.param() == null ? "" : Lang.t("\nParameter: ", "\nParâmetro: ") + i.param()));
            pathToIssue.setCaretPosition(0);
        }
        if (issueLogModel != null) issueLogModel.show(i);
    }




    private JComponent buildScope() {
        // One section set 20px in from the page: help and gear in the gutter,
        // the heading, one sentence, then the editor.
        JButton gear = barfsuite.ui.Glyphs.button(barfsuite.ui.Glyphs.gear(21, Theme.TEXT),
                Lang.t("Scope settings", "Configurações de escopo"), null);
        gear.setBorder(null);
        gear.addActionListener(e -> {
            JPopupMenu m = new JPopupMenu();
            JMenuItem clear = new JMenuItem(Lang.t("Restore defaults", "Restaurar padrões"));
            clear.setFont(Ui.PLAIN);
            clear.addActionListener(a -> { ctx.scope().include().clear(); ctx.scope().exclude().clear(); ctx.scopeChanged(); });
            m.add(clear);
            m.show(gear, 0, gear.getHeight());
        });
        JPanel section = barfsuite.ui.Sections.section(Lang.t("Target scope", "Escopo do alvo"),
                Lang.t("Use these settings to define exactly what hosts and URLs constitute the target for your current "
              + "work. This configuration affects the behaviour of tools throughout the suite.",
                            "Use estas configurações para definir exatamente quais hosts e URLs constituem o alvo do "
                            + "seu trabalho atual. Esta configuração afeta o comportamento das ferramentas em toda a suíte."),
                gear, null, new ScopeEditor(ctx, ctx.scope()));
        section.setBorder(Ui.pad(28, 20, 20, 20));
        return barfsuite.ui.Sections.page(section);
    }

    /** Insert only newly-discovered nodes, preserving expansion and selection. */
    private void syncTree() {
        if (treeModel == null || tree == null) return;
        sync(siteMap.root());
        // With an invisible root, its children (hosts) only show once the root
        // path is expanded; expand it whenever new hosts appear.
        javax.swing.tree.TreeNode rootTn = (javax.swing.tree.TreeNode) treeModel.getRoot();
        tree.expandPath(new TreePath(rootTn));
        // Auto-select the first host so the panes populate when the tab is first viewed.
        if (tree.getSelectionPath() == null && tree.getRowCount() > 0) {
            tree.setSelectionRow(0);
        }
        refreshSelectedItems();
        syncMapCard();
    }

    private void sync(SiteMap.Node sm) {
        DefaultMutableTreeNode tn = treeNodes.get(sm);
        if (tn == null) return;
        for (SiteMap.Node child : sm.children.values()) {
            DefaultMutableTreeNode childTn = treeNodes.get(child);
            boolean visible = nodeVisible(child);
            if (childTn == null) {
                if (!visible) continue;
                childTn = new DefaultMutableTreeNode(child);
                treeNodes.put(child, childTn);
                treeModel.insertNodeInto(childTn, tn, tn.getChildCount());
            } else if (!visible) {
                // A new exchange can take a node out of view (a folder that is
                // now all not-found items, say); a later one can bring it back.
                treeModel.removeNodeFromParent(childTn);
                removeTreeNodes(child);
                continue;
            }
            sync(child);
        }
    }

    private void removeTreeNodes(SiteMap.Node n) {
        treeNodes.remove(n);
        for (SiteMap.Node c : n.children.values()) removeTreeNodes(c);
    }

    /**
     * The site map filter bar: a clickable summary that opens the full filter
     * and full-text search, plus a quick URL search, matching the proxy history.
     */
    private JComponent buildItemsFilterBar() {
        itemsFilterButton = Ui.filterButton();
        itemsFilterButton.setText(Lang.t("Site map filter: ", "Filtro do mapa de sites: ") + itemsFilter.summary());
        itemsFilterButton.addActionListener(e -> {
            java.awt.Window owner = SwingUtilities.getWindowAncestor(itemsTable);
            new barfsuite.proxy.FilterDialog(owner, Lang.t("Site map filter", "Filtro do mapa de sites"),
                    itemsFilter, true, TargetTool.this::applyItemsFilter).setVisible(true);
        });
        JButton help = Ui.helpButton(Lang.t("Site map", "Mapa de sites"),
                Lang.t("The site map records every host, folder and request observed by the suite.\n"
                + "The filter above determines which items are shown in the tree and the contents table.",
                        "O mapa de sites registra cada host, pasta e requisição observada pela suíte.\n"
                        + "O filtro acima determina quais itens são mostrados na árvore e na tabela de conteúdos."));
        help.setIcon(barfsuite.ui.Glyphs.help(21, Theme.TEXT));
        help.setBorder(null);
        help.setVerticalAlignment(SwingConstants.TOP);
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setOpaque(false);
        itemsFilterButton.setPreferredSize(new Dimension(itemsFilterButton.getPreferredSize().width, Ui.tall(22)));
        bar.add(itemsFilterButton, BorderLayout.CENTER);
        bar.add(help, BorderLayout.EAST);
        // 10px under the bar, then the hairline that closes the page's head.
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER), Ui.pad(5, 10, 10, 12)));
        return bar;
    }

    private void applyItemsFilter() {
        if (itemsModel == null) return;
        itemsModel.setFilter(itemsFilter::test);
        if (itemsFilterButton != null) itemsFilterButton.setText(Lang.t("Site map filter: ", "Filtro do mapa de sites: ") + itemsFilter.summary());
        // The full rebuild walks the whole map; while the site map is hidden it
        // waits, and the tab takes the filter when it comes back (a sync adds
        // what passes and removes what no longer does).
        if (isShown()) rebuildTree();
        else treeDirty = true;
    }

    /** The filter travels with the project. */
    @Override public java.io.Serializable saveState() { return itemsFilter.copy(); }

    @Override public void restoreState(java.io.Serializable state) {
        if (!(state instanceof barfsuite.proxy.HistoryFilter f)) return;
        f.scope = ctx.scope();
        itemsFilter.copyFrom(f);
        SwingUtilities.invokeLater(this::applyItemsFilter);
    }

    /** Refresh the items table for the selected node without stealing selection. */
    private void refreshSelectedItems() {
        if (tree == null || itemsModel == null) return;
        if (selectedNodes == null || selectedNodes.isEmpty()) return;
        int sel = itemsTable.getSelectedRow();
        itemsModel.setEntries(unionEntries(selectedNodes));
        if (sel >= 0 && sel < itemsModel.getRowCount()) {
            itemsTable.setRowSelectionInterval(sel, sel);
        }
    }

    private void showTreeSelection() {
        TreePath[] paths = tree.getSelectionPaths();
        selectedNodes = new java.util.ArrayList<>();
        if (paths != null) {
            for (TreePath p : paths) {
                DefaultMutableTreeNode tn = (DefaultMutableTreeNode) p.getLastPathComponent();
                if (tn.getUserObject() instanceof SiteMap.Node node) selectedNodes.add(node);
            }
        }
        selectedNode = selectedNodes.isEmpty() ? null : selectedNodes.get(selectedNodes.size() - 1);
        itemsModel.setEntries(unionEntries(selectedNodes));
        if (itemsModel.getRowCount() > 0) itemsTable.setRowSelectionInterval(0, 0);
        refreshIssues();
    }

    /** Deduplicated union of the request entries under all the given nodes. */
    private java.util.List<LogEntry> unionEntries(java.util.List<SiteMap.Node> nodes) {
        java.util.LinkedHashMap<String, LogEntry> union = new java.util.LinkedHashMap<>();
        for (SiteMap.Node n : nodes) {
            for (LogEntry e : n.entries()) {
                if (e.service() == null || e.request() == null) continue;
                String k = e.service().url() + "|" + e.request().method() + " " + e.pathAndQuery();
                union.putIfAbsent(k, e);
            }
        }
        return new java.util.ArrayList<>(union.values());
    }

    private void showItem() {
        int row = itemsTable.getSelectedRow();
        pair.show(row < 0 ? null : itemsModel.at(row));
    }

    private void installTreeMenu() {
        tree.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e)  { maybe(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { maybe(e); }
            private void maybe(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                TreePath p = tree.getPathForLocation(e.getX(), e.getY());
                if (p == null) return;
                // A right-click inside a selection of several keeps it: the menu then acts on all of them.
                if (!tree.isPathSelected(p)) tree.setSelectionPath(p);
                DefaultMutableTreeNode tn = (DefaultMutableTreeNode) p.getLastPathComponent();
                SiteMap.Node node = (SiteMap.Node) tn.getUserObject();
                java.util.List<SiteMap.Node> chosen = new ArrayList<>();
                TreePath[] sel = tree.getSelectionPaths();
                if (sel != null) for (TreePath sp : sel) {
                    Object o = ((DefaultMutableTreeNode) sp.getLastPathComponent()).getUserObject();
                    if (o instanceof SiteMap.Node n && n.service != null) chosen.add(n);
                }
                (chosen.size() > 1 ? buildManyMenu(chosen) : buildNodeMenu(node)).show(tree, e.getX(), e.getY());
            }
        });
    }

    /** The menu for several hosts, folders or items chosen together: each action covers all of them. */
    private JPopupMenu buildManyMenu(java.util.List<SiteMap.Node> nodes) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem t = new JMenuItem(nodes.size() + Lang.t(" items selected", " itens selecionados"));
        t.setEnabled(false);
        menu.add(t);
        menu.addSeparator();
        addItem(menu, Lang.t("Add to scope", "Adicionar ao escopo"), () -> {
            for (SiteMap.Node n : nodes) ctx.scope().includeUrl(n.service, n.path, n.isHost);
            ctx.scopeChanged();
        });
        addItem(menu, Lang.t("Remove from scope", "Remover do escopo"), () -> {
            for (SiteMap.Node n : nodes) ctx.scope().removeUrl(n.service, n.path, n.isHost);
            ctx.scopeChanged();
        });
        menu.addSeparator();
        java.util.function.Predicate<Issue> under = i -> {
            for (SiteMap.Node n : nodes) {
                if (!i.host().equalsIgnoreCase(n.service.host())) continue;
                // Segment-bounded: "/admin" must not take the issues of
                // "/admin2", so the path has to be the node's own or sit in a
                // segment of it. Host nodes carry an empty path and take every
                // issue on the host, as before.
                if (n.isHost || under(n.path, i.path())) return true;
            }
            return false;
        };
        addItem(menu, Lang.t("Report issues", "Relatar issues"), () -> {
            java.util.List<Issue> found = new java.util.ArrayList<>();
            for (Issue i : ctx.issues()) if (under.test(i)) found.add(i);
            barfsuite.report.Export.reportDialog(ctx.frame(), found, "barfsuite-report");
        });
        addItem(menu, Lang.t("Delete issues", "Excluir issues"), () -> ctx.removeIssuesWhere(under));
        menu.addSeparator();
        final java.util.List<LogEntry> ents = new java.util.ArrayList<>(), requested = new java.util.ArrayList<>();
        for (SiteMap.Node n : nodes) for (LogEntry e : n.entries()) if (!ents.contains(e)) {
            ents.add(e);
            if (!siteMap.isLinked(e) && e.request() != null) requested.add(e);
        }
        if (ctx.canScan()) {
            addItem(menu, Lang.t("Passively scan selected items", "Fazer scan passivo dos itens selecionados"), () -> sendToScanner(requested, "passive")).setEnabled(!requested.isEmpty());
            addItem(menu, Lang.t("Actively scan selected items", "Fazer scan ativo dos itens selecionados"), () -> sendToScanner(requested, null)).setEnabled(!requested.isEmpty());
            menu.addSeparator();
        }
        addItem(menu, Lang.t("Delete selected items", "Excluir itens selecionados"), () -> {
            boolean any = false;
            for (SiteMap.Node n : nodes) {
                java.util.List<LogEntry> gone = n.entries();
                if (n.entry != null) gone.add(n.entry);
                if (siteMap.remove(n)) { any = true; forget(gone); }
            }
            if (any) rebuildTree();
        });
        addItem(menu, Lang.t("Copy URLs in selected items", "Copiar URLs dos itens selecionados"), () -> {
            StringBuilder sb = new StringBuilder();
            for (LogEntry e : ents) sb.append(e.url()).append('\n');
            barfsuite.ui.MessageActions.clip(sb.toString().trim());
        });
        addItem(menu, Lang.t("Save selected items", "Salvar itens selecionados"), () -> barfsuite.report.Export.saveItemsDialog(ctx.frame(), requested)).setEnabled(!requested.isEmpty());
        return menu;
    }

    private JPopupMenu buildNodeMenu(SiteMap.Node node) {
        JPopupMenu menu = new JPopupMenu();
        // The heading is the address in bold behind the host's padlock, as in the reference.
        String address = node.isHost ? node.service.url() + "/"
                : node.entry != null && node.children.isEmpty() ? node.entry.url() : node.path;
        JLabel t = new JLabel(Ui.truncate(address, 60));
        t.setFont(Ui.BOLD);
        t.setForeground(Theme.TAB_TEXT_ON);
        if (node.service != null) t.setIcon(SiteIcons.host(node.service.secure(), false));
        t.setIconTextGap(Ui.em(8));
        t.setBorder(Ui.pad(5, 10, 5, 14));
        menu.add(t);
        menu.addSeparator();
        // One item that reads as the opposite of the node's state, as in the
        // reference: a node already in scope offers to leave it.
        boolean inScope = node.service != null
                && ctx.scope().isInScope(node.service, node.isHost ? "/" : node.path);
        if (inScope) {
            addItem(menu, Lang.t("Remove from scope", "Remover do escopo"), () -> {
                ctx.scope().removeUrl(node.service, node.path, node.isHost);
                ctx.scopeChanged();
            });
        } else {
            addItem(menu, Lang.t("Add to scope", "Adicionar ao escopo"), () -> {
                ctx.scope().includeUrl(node.service, node.path, node.isHost);
                ctx.scopeChanged();
            });
        }
        menu.addSeparator();
        final String word = node.isHost ? Lang.t("host", "host") : Lang.t("branch", "ramo");
        final String url = node.service == null ? null
                : node.isHost ? node.service.url() : node.service.url() + node.path;
        // What was really requested at or under this node: only that is ever sent to a scan.
        final java.util.List<LogEntry> ents = node.entries();
        final java.util.List<LogEntry> requested = new java.util.ArrayList<>();
        for (LogEntry e : ents) if (!siteMap.isLinked(e) && e.request() != null) requested.add(e);
        final LogEntry le = node.entry;
        final boolean single = le != null && node.children.isEmpty();

        addItem(menu, Lang.t("Expand branch", "Expandir ramo"), () -> expandBranch(node));
        addItem(menu, Lang.t("Expand requested items", "Expandir itens requisitados"), () -> expandRequested(node));
        menu.addSeparator();

        if (node.service != null) {
            final String host = node.service.host();
            addItem(menu, Lang.t("Report issues", "Relatar issues"), () -> {
                java.util.List<Issue> hostIssues = new java.util.ArrayList<>();
                for (Issue i : ctx.issues()) if (i.host().equalsIgnoreCase(host)) hostIssues.add(i);
                barfsuite.report.Export.reportDialog(ctx.frame(), hostIssues, "barfsuite-report-" + host);
            });
            addItem(menu, Lang.t("Delete issues", "Excluir issues"), () -> ctx.removeIssuesWhere(i -> i.host().equalsIgnoreCase(host)));
            menu.addSeparator();
        }

        // Scan opens the scan window on this address; the two beneath it work on what is already in the map.
        if (url != null && ctx.canScan()) {
            addItem(menu, Lang.t("Scan", "Escanear"), () -> ctx.openScan(url));
            JMenuItem passive = addItem(menu, single ? Lang.t("Passively scan this item", "Fazer scan passivo deste item")
                            : Lang.t("Passively scan this ", "Fazer scan passivo deste ") + word,
                    () -> sendToScanner(requested, "passive"));
            JMenuItem active = addItem(menu, single ? Lang.t("Actively scan this item", "Fazer scan ativo deste item")
                            : Lang.t("Actively scan this ", "Fazer scan ativo deste ") + word,
                    () -> sendToScanner(requested, null));
            passive.setEnabled(!requested.isEmpty());
            active.setEnabled(!requested.isEmpty());
            menu.addSeparator();
        }

        if (single) {
            // One request: the send-to tools, as the reference lists them for an item.
            for (String tool : ctx.sinkNames()) {
                if (barfsuite.ui.Engagement.isEngagement(tool) || "scanner".equals(tool)) continue;
                final String to = tool; final LogEntry e = le;
                addItem(menu, Lang.t("Send to ", "Enviar para o ") + Ui.sentence(to), () -> ctx.sendTo(to, e.service(),
                        e.request() == null ? null : e.request().copy(),
                        e.response() == null ? null : e.response().copy(), null));
            }
            if (le.response() != null) {
                addItem(menu, Lang.t("Show response in browser", "Mostrar resposta no navegador"), () -> barfsuite.ui.MessageActions.openResponseInBrowser(
                        ctx.frame(), ctx, le.service(), le.request(), le.response()));
            }
            if (le.request() != null) {
                addItem(menu, Lang.t("Request in browser", "Requisição no navegador"),
                        () -> barfsuite.ui.MessageActions.openRequestInBrowser(ctx.frame(), le.service(), le.request()));
            }
            addItem(menu, Lang.t("Record an issue", "Registrar uma issue"), () -> barfsuite.ui.ManualIssue.record(ctx.frame(), ctx,
                    le.service(), le.request(), le.response()));
        }
        LogEntry rep = le != null ? le : ents.isEmpty() ? null : ents.get(0);
        addEngagementSubmenu(menu, rep, single);
        menu.addSeparator();

        addItem(menu, Lang.t("Delete ", "Excluir ") + (single ? Lang.t("item", "item") : word), () -> deleteNode(node));
        if (single) {
            addItem(menu, Lang.t("Copy URL", "Copiar URL"), () -> barfsuite.ui.MessageActions.clip(le.url()));
            if (le.request() != null) {
                addItem(menu, Lang.t("Copy as curl command (bash)", "Copiar como comando curl (bash)"),
                        () -> barfsuite.ui.MessageActions.clip(barfsuite.ui.MessageActions.curl(le.service(), le.request())));
            }
            JMenuItem links = addItem(menu, Lang.t("Copy links", "Copiar links"),
                    () -> barfsuite.ui.MessageActions.clip(barfsuite.ui.MessageActions.linksIn(le.response(), le.url())));
            links.setEnabled(le.response() != null);
            addItem(menu, Lang.t("Save item", "Salvar item"), () -> barfsuite.report.Export.saveItemsDialog(ctx.frame(), java.util.List.of(le)));
        } else {
            JMenuItem urls = addItem(menu, Lang.t("Copy URLs in this ", "Copiar URLs deste ") + word, () -> {
                StringBuilder sb = new StringBuilder();
                for (LogEntry e : ents) sb.append(e.url()).append('\n');
                barfsuite.ui.MessageActions.clip(sb.toString().trim());
            });
            JMenuItem links = addItem(menu, Lang.t("Copy links in this ", "Copiar links deste ") + word, () -> {
                java.util.LinkedHashSet<String> found = new java.util.LinkedHashSet<>();
                for (LogEntry e : ents) if (e.response() != null) {
                    String t2 = barfsuite.ui.MessageActions.linksIn(e.response(), e.url());
                    if (!t2.isEmpty()) java.util.Collections.addAll(found, t2.split("\n"));
                }
                barfsuite.ui.MessageActions.clip(String.join("\n", found));
            });
            JMenuItem save = addItem(menu, Lang.t("Save items", "Salvar itens"), () -> barfsuite.report.Export.saveItemsDialog(ctx.frame(), requested));
            urls.setEnabled(!ents.isEmpty());
            links.setEnabled(!requested.isEmpty());
            save.setEnabled(!requested.isEmpty());
        }
        menu.addSeparator();

        addItem(menu, Lang.t("Compare site maps", "Comparar mapas de sites"), () -> CompareSiteMaps.open(ctx, siteMap));
        menu.addSeparator();

        // View: how the request and response below the table are laid out.
        JMenu view = new JMenu(Lang.t("View", "Visualização"));
        view.setFont(Ui.PLAIN);
        String[] modes = {Lang.t("Left/right split", "Divisão esquerda/direita"),
                Lang.t("Top/bottom split", "Divisão superior/inferior"), Lang.t("Tabs", "Abas")};
        for (int i = 0; i < modes.length; i++) {
            final int mode = i;
            JMenuItem mi = new JMenuItem(modes[i]);
            mi.setFont(Ui.PLAIN);
            mi.addActionListener(e -> { if (pair != null) pair.setMode(mode); });
            view.add(mi);
        }
        menu.add(view);
        addItem(menu, Lang.t("Show new site map window", "Abrir novo mapa de sites em janela"), this::newWindow);
        menu.addSeparator();
        addItem(menu, Lang.t("Site map documentation", "Documentação do mapa de sites"), () -> barfsuite.ui.AboutDialog.open(barfsuite.ui.Unbuilt.PROJECT_URL + "#readme"));
        return menu;
    }

    /** The deepest node that stands for exactly this item. */
    private static SiteMap.Node nodeOf(SiteMap.Node from, LogEntry le) {
        for (SiteMap.Node c : from.children.values()) {
            SiteMap.Node deeper = nodeOf(c, le);
            if (deeper != null) return deeper;
            if (c.entry == le) return c;
        }
        return null;
    }

    /** Hand what was requested under a node to the scanner as one task: looked at only ({@code "passive"}) or audited. */
    private void sendToScanner(java.util.List<LogEntry> requested, String how) {
        for (LogEntry e : requested) ctx.sendTo("scanner", e.service(), e.request().copy(), null, how);
    }

    /** Take a host, branch or item out of the site map. The proxy history keeps its record. */
    private void deleteNode(SiteMap.Node node) {
        java.util.List<LogEntry> gone = node.entries();
        if (node.entry != null) gone.add(node.entry);
        if (!siteMap.remove(node)) return;
        forget(gone);
        rebuildTree();
    }

    /** Mark deleted items so they stay out of the map when the project is opened again. */
    private void forget(java.util.List<LogEntry> gone) {
        for (LogEntry e : gone) {
            if (e.offSiteMap()) continue;
            e.setOffSiteMap(true);
            if (!"link".equals(e.tool())) ctx.store().updated(e);
        }
    }

    /** Open the branch only as far as there is something that was requested. */
    private void expandRequested(SiteMap.Node node) {
        DefaultMutableTreeNode tn = treeNodes.get(node);
        if (tn != null) expandRequested(new TreePath(tn.getPath()));
    }

    private boolean expandRequested(TreePath path) {
        DefaultMutableTreeNode tn = (DefaultMutableTreeNode) path.getLastPathComponent();
        SiteMap.Node n = (SiteMap.Node) tn.getUserObject();
        boolean any = n.entry != null && !siteMap.isLinked(n.entry);
        boolean under = false;
        for (int i = 0; i < tn.getChildCount(); i++) under |= expandRequested(path.pathByAddingChild(tn.getChildAt(i)));
        if (under) tree.expandPath(path);
        return any || under;
    }

    /** A second site map in its own window, kept up to date like the first and filtered on its own. */
    private void newWindow() {
        TargetTool other = new TargetTool();
        other.secondary = true;
        other.init(ctx);
        JFrame f = new JFrame(Lang.t("Site map", "Mapa de sites"));
        f.setIconImages(barfsuite.ui.AppIcon.images());
        f.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        f.getContentPane().add(other.buildSiteMap());
        other.reloadSiteMap(ctx.store().all());
        java.awt.Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        f.pack();
        f.setSize(Math.min(Math.max(f.getWidth(), 1100), screen.width), Math.min(Math.max(f.getHeight(), 700), screen.height));
        f.setLocationRelativeTo(ctx.frame());
        // Disposing the window withdraws the listeners init registered, so a
        // closed secondary site map stops queueing bursts into its sync timer
        // and link hunt for good.
        f.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) { other.detach(); }
        });
        f.setVisible(true);
    }

    /** True for a site map shown in its own window: it mirrors the first and reports nothing of its own. */
    private boolean secondary;

    /** Expand the whole subtree under the node the context menu was raised on. */
    private void expandBranch(SiteMap.Node node) {
        javax.swing.tree.TreePath sel = tree.getSelectionPath();
        if (sel != null) expandAll(sel);
    }

    private void expandAll(javax.swing.tree.TreePath path) {
        javax.swing.tree.TreeNode n = (javax.swing.tree.TreeNode) path.getLastPathComponent();
        for (int i = 0; i < n.getChildCount(); i++) {
            expandAll(path.pathByAddingChild(n.getChildAt(i)));
        }
        tree.expandPath(path);
    }

    /**
     * The engagement-tools submenu. {@code includeRequestTools} false drops the
     * tools that need a single specific request (a CSRF PoC), leaving the ones
     * that work from a path (content discovery), for a host or folder node.
     */
    private void addEngagementSubmenu(JPopupMenu menu, LogEntry le, boolean includeRequestTools) {
        if (le == null || le.request() == null) return;
        java.util.List<String> eng = new java.util.ArrayList<>();
        for (String tool : ctx.sinkNames()) {
            if (!barfsuite.ui.Engagement.isEngagement(tool)) continue;
            if (!includeRequestTools && barfsuite.ui.Engagement.needsRequest(tool)) continue;
            eng.add(tool);
        }
        if (eng.isEmpty()) return;
        JMenu sub = new JMenu(Lang.t("Engagement tools", "Ferramentas de engajamento"));
        sub.setFont(Ui.PLAIN);
        for (String tool : eng) {
            final String to = tool; final LogEntry e = le;
            JMenuItem mi = new JMenuItem(barfsuite.ui.Engagement.label(to));
            mi.setFont(Ui.PLAIN);
            mi.addActionListener(ev -> ctx.sendTo(to, e.service(),
                    e.request() == null ? null : e.request().copy(),
                    e.response() == null ? null : e.response().copy(), null));
            sub.add(mi);
        }
        menu.add(sub);
    }

    private JMenuItem addItem(JPopupMenu menu, String label, Runnable r) {
        JMenuItem mi = new JMenuItem(Ui.sentence(label));
        mi.setFont(Ui.PLAIN);
        mi.addActionListener(e -> r.run());
        menu.add(mi);
        return mi;
    }

    private static class ItemsModel extends AbstractTableModel {
    public static final long serialVersionUID = -4480734423762641786L;
        private final String[] cols = {Lang.t("Host", "Host"), Lang.t("Method", "Método"), "URL",
                Lang.t("Params", "Parâmetros"), Lang.t("Status code", "Código de status"), Lang.t("Length", "Tamanho"),
                Lang.t("MIME type", "Tipo MIME"), Lang.t("Title", "Título"),
                Lang.t("Notes", "Notas"), Lang.t("Time requested", "Hora da requisição")};
        private final java.text.SimpleDateFormat stamp = new java.text.SimpleDateFormat("HH:mm:ss d MMM yyyy");
        private List<LogEntry> all = new ArrayList<>();
        private List<LogEntry> entries = new ArrayList<>();
        private java.util.function.Predicate<LogEntry> filter = e -> true;

        void setEntries(List<LogEntry> e) { this.all = new ArrayList<>(e); reapply(); }

        void setFilter(java.util.function.Predicate<LogEntry> f) {
            this.filter = f == null ? e -> true : f;
            reapply();
        }

        private void reapply() {
            entries = new ArrayList<>();
            for (LogEntry e : all) if (filter.test(e)) entries.add(e);
            fireTableDataChanged();
        }

        LogEntry at(int r) { return (r >= 0 && r < entries.size()) ? entries.get(r) : null; }

        @Override public int getRowCount() { return entries.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 3 ? Boolean.class : String.class; }

        @Override public Object getValueAt(int r, int c) {
            LogEntry e = entries.get(r);
            return switch (c) {
                case 0 -> e.service().url();
                case 1 -> e.request() == null || "link".equals(e.tool()) ? "" : e.request().method();
                case 2 -> e.pathAndQuery();
                case 3 -> e.request() != null && e.request().hasParameters();
                case 4 -> e.status() == 0 ? "" : String.valueOf(e.status());
                case 5 -> e.responseLen() == 0 ? "" : String.valueOf(e.responseLen());
                case 6 -> e.mimeType();
                case 7 -> e.title();
                case 8 -> e.notes() == null ? "" : e.notes();
                default -> e.time() == null || "link".equals(e.tool()) ? "" : stamp.format(e.time());
            };
        }
    }
}
