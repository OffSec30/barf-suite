package barfsuite.agent;

import barfsuite.ai.ProviderStore;

import java.util.List;
import java.util.Map;

/**
 * Assembles the agent stack on top of the suite - stores, hosts, session host,
 * runtime support, the tool window and its settings page - and registers it all.
 * Called from Bootstrap.registerTools once the other tools (Proxy included) are
 * registered, so the bridges can find the proxy server and its CA.
 */
public final class AgentWiring {
    private AgentWiring() {}

    public static void register(barfsuite.core.SuiteContext ctx, barfsuite.ui.SuiteFrame frame,
                                java.nio.file.Path home) {
        ProviderStore providers = new ProviderStore(home);
        SkillStore skills = new SkillStore(home);
        MemoryStore memory = new MemoryStore(home);
        // The store never calls the network: embeddings come from the local
        // deterministic embedder (char n-grams), so the KB indexes offline and
        // queries and chunks always share one vector space.
        RagStore rag = new RagStore(home, RagEmbedder::local);
        SubagentStore subagents = new SubagentStore(home, AgentSessionHost.AGENT_TOOLS);
        BarfSuiteHosts hosts = new BarfSuiteHosts(ctx, home);
        // The Render view of the message editor renders a captured response in
        // the shared browser (its own origin, real subresource requests) - the
        // inline preview cannot route any request, so this is the honest path.
        ctx.setBrowserRender((url, html, onFailure) ->
                hosts.browserController().renderCaptured(url, html, onFailure));
        BarfSuiteSupport support = new BarfSuiteSupport(providers, skills, memory, rag, subagents);
        AgentSessionHost sessions = new AgentSessionHost(ctx, hosts, support, home);
        support.setSessions(sessions);

        // The embedded red team KB: extract the shipped docs and index them once
        // (marker-driven). Daemon so boot stays snappy; the embedder is local, so
        // a failure here means disk trouble - retried on the next boot and the
        // operator sees an alert on success.
        runDaemon(ctx, () -> {
            try {
                int n = RagKb.ingestMissing(rag, RagKb.extract(home));
                if (n > 0) ctx.alert("agente", "RAG red team: " + n
                        + " trechos da base de conhecimento embutida indexados");
            } catch (Exception e) {
                System.err.println("[rag-kb] seed falhou (repete no próximo boot): " + e);
            }
        });

        barfsuite.agent.ui.AgentToolWindow window =
                new barfsuite.agent.ui.AgentToolWindow(ctx, sessions, support, home);
        window.setProviderStore(providers);
        window.setRagIngest(path -> runDaemon(ctx, () -> {
            try {
                int n = support.ingestRagFile(path);
                ctx.alert("agente", "RAG: " + n + " trechos indexados de " + path.getFileName());
            } catch (Exception e) {
                ctx.alert("agente", "Falha ao indexar no RAG: " + e.getMessage());
            }
        }));
        window.setBrowserClear(() -> runDaemon(ctx, () -> {
            try {
                hosts.browserController().clearData();
            } catch (Exception e) {
                ctx.alert("agente", "Falha ao limpar o navegador do agente: " + e.getMessage());
            }
        }));
        frame.register(window);

        // "Send to Agent" in every suite tab: the "Send to" menus list sinks
        // dynamically, so one registration puts the agent in all of them.
        ctx.registerSink("agente", (svc, req, resp, caption) ->
                window.attachFromSuite(caption, svc, req, resp));

        // Settings > Tools > Agent: providers, agent defaults, memory, RAG, browser.
        // The category key stays the canonical English "Agent"; pageName decides
        // what the tree shows, so the registration matches in either language.
        barfsuite.ui.SettingsDialog.register("Agent",
                () -> new barfsuite.agent.ui.AgentSettingsPanel(
                        settingsDelegate(ctx, providers, support, hosts)));
    }

    private static void runDaemon(barfsuite.core.SuiteContext ctx, Runnable work) {
        Thread t = new Thread(() -> {
            try {
                work.run();
            } catch (Exception e) {
                ctx.alert("agente", "Erro: " + e.getMessage());
            }
        }, "barfsuite-agent-wiring");
        t.setDaemon(true);
        t.start();
    }

    private static barfsuite.agent.ui.AgentSettingsPanel.Delegate settingsDelegate(
            barfsuite.core.SuiteContext ctx, ProviderStore providers, BarfSuiteSupport support,
            BarfSuiteHosts hosts) {
        return new barfsuite.agent.ui.AgentSettingsPanel.Delegate() {
            @Override public List<barfsuite.ai.AiTypes.Provider> loadProviders() { return providers.all(); }

            @Override public void saveProviders(List<barfsuite.ai.AiTypes.Provider> all, String defaultId) {
                providers.save(all, defaultId);
            }

            @Override public String defaultProviderId() { return providers.defaultProviderId(); }

            @Override public SessionMode defaultMode() {
                try {
                    return SessionMode.valueOf(ctx.settings().get("agent.defaultMode", "SEGURO"));
                } catch (RuntimeException e) {
                    return SessionMode.SEGURO;
                }
            }

            @Override public void saveDefaultMode(SessionMode mode) {
                ctx.settings().set("agent.defaultMode", mode.name());
            }

            @Override public int maxIterations() {
                return Math.max(30, Math.min(1000, ctx.settings().getInt("agent.maxIterations", 32)));
            }

            @Override public void saveMaxIterations(int max) {
                ctx.settings().setInt("agent.maxIterations", Math.max(30, Math.min(1000, max)));
            }

            @Override public List<Map<String, Object>> memories() { return support.memoryListAll(); }

            @Override public boolean deleteMemory(String id) { return support.memoryDelete(id); }

            @Override public void ingestRag(java.nio.file.Path file) {
                runDaemon(ctx, () -> {
                    try {
                        int n = support.ingestRagFile(file);
                        ctx.alert("agente", "RAG: " + n + " trechos indexados de " + file.getFileName());
                    } catch (Exception e) {
                        ctx.alert("agente", "Falha ao indexar no RAG: " + e.getMessage());
                    }
                });
            }

            @Override public void clearBrowserData() {
                runDaemon(ctx, () -> {
                    try {
                        hosts.browserController().clearData();
                    } catch (Exception e) {
                        ctx.alert("agente", "Falha ao limpar o navegador do agente: " + e.getMessage());
                    }
                });
            }
        };
    }
}
