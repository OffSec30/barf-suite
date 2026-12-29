package barfsuite.ui;

import barfsuite.core.SuiteContext;
import javax.swing.SwingUtilities;
import java.nio.file.Path;

/** Registers every tool with the suite shell, in tab order. */
public final class Bootstrap {
    private Bootstrap() {}

    /** Registers every tool with the suite shell, in tab order, and returns the loader that runs extensions loaded at run time. */
    public static barfsuite.extensions.ExtensionLoader registerTools(SuiteContext ctx, SuiteFrame frame, Path home) throws Exception {
        // Extensions loaded at run time come and go after the window is built; their loader is made here so it lives as long as the shell,
        // and keeps its list under the home folder so the extensions load again next time.
        barfsuite.extensions.ExtensionLoader extensions =
                new barfsuite.extensions.ExtensionLoader(ctx, frame, home.resolve("extensions.tsv"));

        // Top-level tabs, one per tool. WebSockets lives
        // under Proxy; session handling is a window from the menu; CSRF PoC and
        // content discovery are right-click engagement tools (registered below).
        frame.register(new barfsuite.dashboard.DashboardTool());
        frame.register(new barfsuite.target.TargetTool());
        frame.register(new barfsuite.proxy.ProxyTool());
        frame.register(new barfsuite.scanner.ScannerTool());
        frame.register(new barfsuite.intruder.IntruderTool(ctx));
        frame.register(new barfsuite.repeater.RepeaterTool());
        frame.register(new barfsuite.collaborator.CollaboratorTool());
        frame.register(new barfsuite.sequencer.SequencerTool());
        frame.register(new barfsuite.decoder.DecoderTool());
        frame.register(new barfsuite.comparer.ComparerTool());
        frame.register(new barfsuite.logger.LoggerTool());
        frame.register(new barfsuite.organizer.OrganizerTool());
        frame.register(new barfsuite.extensions.ExtensionsTool(extensions));
        frame.register(new barfsuite.discover.DiscoverTool());

        // Registered last: the tab lands at the far end, and its bridges need
        // ProxyTool (and its CA) to already exist.
        barfsuite.agent.AgentWiring.register(ctx, frame, home);

        registerEngagementActions(ctx);
        return extensions;
    }

    /**
     * Right-click actions that open their own window (engagement tools),
     * plus the session-macro recorder, all surfaced through the "send to ..."
     * context menu rather than as main tabs.
     */
    private static void registerEngagementActions(SuiteContext ctx) {
        // Registered in the order the submenu lists them.
        ctx.registerSink("find references", (svc, req, resp, cap) -> SwingUtilities.invokeLater(() ->
                new barfsuite.engagement.FindWindow(ctx, barfsuite.engagement.FindWindow.Kind.REFERENCES, svc, req).setVisible(true)));
        ctx.registerSink("find comments", (svc, req, resp, cap) -> SwingUtilities.invokeLater(() ->
                new barfsuite.engagement.FindWindow(ctx, barfsuite.engagement.FindWindow.Kind.COMMENTS, svc, req).setVisible(true)));
        ctx.registerSink("find scripts", (svc, req, resp, cap) -> SwingUtilities.invokeLater(() ->
                new barfsuite.engagement.FindWindow(ctx, barfsuite.engagement.FindWindow.Kind.SCRIPTS, svc, req).setVisible(true)));
        ctx.registerSink("analyse target", (svc, req, resp, cap) -> SwingUtilities.invokeLater(() ->
                new barfsuite.engagement.AnalysisWindow(ctx, svc, req).setVisible(true)));
        ctx.registerSink("compare site maps", (svc, req, resp, cap) -> SwingUtilities.invokeLater(() ->
                new barfsuite.engagement.CompareSiteMapsWindow(ctx, svc, req).setVisible(true)));
        ctx.registerSink("CSRF PoC", (svc, req, resp, cap) ->
                SwingUtilities.invokeLater(() -> new barfsuite.csrf.CsrfWindow(ctx, svc, req).setVisible(true)));
        ctx.registerSink("clickjacking PoC", (svc, req, resp, cap) ->
                SwingUtilities.invokeLater(() -> new barfsuite.clickjack.ClickjackWindow(ctx, svc, req).setVisible(true)));
        ctx.registerSink("content discovery", (svc, req, resp, cap) ->
                SwingUtilities.invokeLater(() -> new barfsuite.discovery.DiscoveryWindow(ctx, svc).setVisible(true)));
        ctx.registerSink("session macro", (svc, req, resp, cap) ->
                ctx.sessions().recordToMacro(svc, req));
    }
}
