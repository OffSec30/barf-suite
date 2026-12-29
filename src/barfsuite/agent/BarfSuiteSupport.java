package barfsuite.agent;

import barfsuite.ai.AiApi;
import barfsuite.ai.AiTypes;
import barfsuite.ai.ProviderStore;
import barfsuite.ui.Lang;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The stores bundle (skills/memory/rag/subagents/providers) wired to the
 * Java stores, plus the subagent runner: a child session runner
 * whose report is the last assistant
 * message, stopped on parent abort or timeoutMin.
 */
public final class BarfSuiteSupport implements AgentRuntimeSupport {

    private final ProviderStore providers;
    private final SkillStore skills;
    private final MemoryStore memory;
    private final RagStore rag;
    private final SubagentStore subagents;
    /** Set once the session host exists; the runner needs it. */
    private volatile AgentSessionService sessions;

    public BarfSuiteSupport(ProviderStore providers, SkillStore skills, MemoryStore memory,
                            RagStore rag, SubagentStore subagents) {
        this.providers = providers;
        this.skills = skills;
        this.memory = memory;
        this.rag = rag;
        this.subagents = subagents;
    }

    public void setSessions(AgentSessionService sessions) { this.sessions = sessions; }

    public ProviderStore providers() { return providers; }
    public SkillStore skills() { return skills; }
    public MemoryStore memory() { return memory; }
    public RagStore rag() { return rag; }
    public SubagentStore subagents() { return subagents; }

    // ---- skills -----------------------------------------------------------------

    @Override public List<Map<String, Object>> listSkills() { return skills.list(); }
    @Override public String loadSkill(String name) { return skills.get(name); }

    // ---- memory -----------------------------------------------------------------

    @Override public Map<String, Object> memorySave(String content, List<String> tags,
                                                    String sessionId, String missionTitle) {
        return memory.add(content, tags, sessionId, missionTitle);
    }

    @Override public List<Map<String, Object>> memoryList(String sessionId) {
        return filterByFolder(memory.list(), sessionId);
    }

    @Override public List<Map<String, Object>> memoryListAll() {
        return memory.list();
    }

    @Override public int memoryDeleteByMission(String missionId) {
        return missionId == null || missionId.isEmpty() ? 0 : memory.removeByMission(missionId);
    }

    @Override public boolean memoryDelete(String id) { return memory.remove(id); }

    @Override public String memoryForPrompt(String sessionId) {
        return memory.forPrompt(sessionId, barfsuite.agent.ui.AgentMissionsPanel::persistedFolderOf);
    }

    /** Keeps only the memories of the session's own folder (or workspace-scope ones). */
    private static List<Map<String, Object>> filterByFolder(List<Map<String, Object>> items, String sessionId) {
        String folder = barfsuite.agent.ui.AgentMissionsPanel.persistedFolderOf(sessionId);
        List<Map<String, Object>> out = new java.util.ArrayList<>(items.size());
        for (Map<String, Object> m : items) {
            Object mid = m.get("missionId");
            String missionId = mid == null ? null : String.valueOf(mid);
            String missionFolder = missionId == null ? "" : barfsuite.agent.ui.AgentMissionsPanel.persistedFolderOf(missionId);
            if (missionFolder.equals(folder)) out.add(m);
        }
        return out;
    }

    // ---- rag ----------------------------------------------------------------------

    @Override public List<Map<String, Object>> ragSearch(String query, int k) {
        return rag.search(query, k);
    }

    /** Embed via the default enabled provider - one call per text (RAG ingest/search). */
    public double[] embed(String text) {
        AiTypes.Provider p = defaultProvider();
        if (p == null) throw new AiTypes.AiError("rag",
                Lang.t("No AI provider enabled - set one up in Settings > Tools > Agent.",
                        "Nenhum provedor de IA habilitado - configure um em Configurações > Ferramentas > Agente."), null);
        return AiApi.embed(p, text);
    }

    /** Ingest a text file into RAG (settings page + tool-window hook). Returns the chunk count. */
    public int ingestRagFile(Path file) throws Exception {
        // size cap: a huge file would stall ingestion on network embed calls
        if (Files.size(file) > MAX_RAG_FILE_BYTES) {
            System.err.println("[rag] file ignored for exceeding 10 MB: " + file);
            return 0;
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        return rag.ingest(String.valueOf(file.getFileName()), text);
    }

    /** RAG ingest input cap: files larger than 10 MB are skipped. */
    private static final long MAX_RAG_FILE_BYTES = 10L * 1024 * 1024;

    // ---- subagents -----------------------------------------------------------------

    @Override public List<String> subagentNames() { return subagents.names(); }

    @Override public boolean hasSubagent(String name) { return subagents.get(name) != null; }

    @Override public Map<String, Object> subagentSpec(String name) { return subagents.spec(name); }

    /**
     * Run a subagent as a real child session and block until terminal. The child
     * inherits the parent's provider/scope/mode (spec overrides), runs with the
     * mission letter as systemPrompt, and its report is the last assistant message.
     */
    @Override
    public Map<String, Object> dispatchSubagent(String name, String task, String parentSessionId,
                                                AiApi.AbortHandle parentAbort, long timeoutMin) {
        Map<String, Object> spec = subagents.spec(name);
        if (spec == null) throw new IllegalArgumentException("Unknown subagent: " + name);
        AgentSessionConfig parent = parentConfig(parentSessionId);
        double temp = numOr(spec.get("temperature"), parent != null ? parent.temperature() : 0.2);
        int iters = (int) numOr(spec.get("maxIterations"), parent != null ? parent.maxIterations() : 32);
        // clamp: the count comes from operator-editable settings/spec - unbounded loops are a footgun
        if (iters < 2) iters = 2;
        if (iters > 200) iters = 200;
        long timeout = (long) numOr(spec.get("timeoutMin"), timeoutMin > 0 ? timeoutMin : 20);
        AiTypes.Provider provider = parent != null && parent.provider() != null
                ? parent.provider() : defaultProviderOrThrow();
        String model = spec.get("model") instanceof String s && !s.isBlank() ? s : provider.model();
        List<String> tools = toolsOf(spec);
        String systemPrompt = String.valueOf(spec.get("systemPrompt"));
        SessionMode mode = modeOf(spec.get("mode"), parent != null ? parent.mode() : SessionMode.SEGURO);
        List<String> scope = parent != null ? parent.scopeHosts() : List.of();
        AgentSessionConfig cfg = new AgentSessionConfig("↳ " + name, "subagent-" + name, provider, model,
                temp, iters, tools, scope, systemPrompt, List.of(), mode, true);

        AgentSessionService svc = sessions;
        if (svc == null) throw new IllegalStateException("The session engine has not initialized yet.");
        String id = svc.create(cfg);
        AgentSessionManager m = svc.live(id);
        if (m == null) throw new IllegalStateException("Subagent session did not become live: " + id);

        // The report is the child's last assistant message (the mission letter
        // makes the final report the strict last output of the last turn).
        AtomicReference<String> lastAssistant = new AtomicReference<>("");
        AtomicReference<String> status = new AtomicReference<>("running");
        CountDownLatch done = new CountDownLatch(1);
        Runnable unsub = m.subscribe(e -> {
            if (AgentEventModel.MESSAGE_APPENDED.equals(e.kind())) {
                Object msg = e.data().get("message");
                if (msg instanceof Map<?, ?> mm && "assistant".equals(mm.get("role"))
                        && mm.get("content") instanceof String c) {
                    lastAssistant.set(c);
                }
            } else if (AgentEventModel.TURN_TERMINAL.equals(e.kind())) {
                status.set(e.str("status"));
                done.countDown();
            }
        });
        m.send(task);

        // Parent abort + wall clock: the child is stopped, the partial report returned.
        long deadline = System.currentTimeMillis() + timeout * 60_000L;
        boolean timedOut = false;
        try {
            while (!done.await(500, TimeUnit.MILLISECONDS)) {
                if (parentAbort != null && parentAbort.aborted() && !m.isBusy()) break;
                if (parentAbort != null && parentAbort.aborted()) m.stop();
                if (!timedOut && System.currentTimeMillis() >= deadline) {
                    timedOut = true;
                    m.stop();
                }
                // A stop that never reached terminal must not hang dispatch forever.
                if (timedOut && System.currentTimeMillis() >= deadline + 60_000L) break;
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            m.stop();
        } finally {
            unsub.run();   // one dispatch must not leave a listener behind forever
        }
        if (timedOut && done.getCount() > 0) status.set("timeout");
        String st = status.get();
        String report = lastAssistant.get();
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("sessionId", id);
        out.put("report", report == null ? "" : report);
        out.put("status", "success".equals(st) ? "completed"
                : ("timeout".equals(st) || timedOut) ? "timeout" : st);
        return out;
    }

    // ---- providers -----------------------------------------------------------------

    @Override public List<AiTypes.Provider> enabledProviders() { return providers.enabled(); }

    @Override public String defaultProviderId() { return providers.defaultProviderId(); }

    /** The default enabled provider, or the first enabled, or null. */
    public AiTypes.Provider defaultProvider() {
        String def = providers.defaultProviderId();
        List<AiTypes.Provider> enabled = providers.enabled();
        for (AiTypes.Provider p : enabled) if (p.id().equals(def)) return p;
        return enabled.isEmpty() ? null : enabled.get(0);
    }

    private AiTypes.Provider defaultProviderOrThrow() {
        AiTypes.Provider p = defaultProvider();
        if (p == null) throw new AiTypes.AiError("subagent",
                Lang.t("No AI provider enabled - set one up in Settings > Tools > Agent.",
                        "Nenhum provedor de IA habilitado - configure um em Configurações > Ferramentas > Agente."), null);
        return p;
    }

    private AgentSessionConfig parentConfig(String parentSessionId) {
        if (parentSessionId == null || sessions == null) return null;
        AgentSessionManager live = sessions.live(parentSessionId);
        return live == null ? null : live.config();
    }

    private static double numOr(Object v, double def) {
        return v instanceof Number n ? n.doubleValue() : def;
    }

    @SuppressWarnings("unchecked")
    private static List<String> toolsOf(Map<String, Object> spec) {
        Object t = spec.get("tools");
        if (t instanceof List<?> l) return (List<String>) l;
        return List.of();
    }

    private static SessionMode modeOf(Object v, SessionMode def) {
        if (!(v instanceof String s)) return def;
        return switch (s.toLowerCase(java.util.Locale.ROOT)) {
            case "seguro" -> SessionMode.SEGURO;
            case "operacional" -> SessionMode.OPERACIONAL;
            case "total" -> SessionMode.TOTAL;
            default -> def;
        };
    }
}
