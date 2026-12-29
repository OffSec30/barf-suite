package barfsuite.agent;

import java.util.List;
import java.util.Map;

/**
 * Support services the runtime hands to tools and the engine: the stores
 * bundle (skills/memory/rag/subagents/providers) plus a few cross-cutting
 * callbacks. Implemented in the integration layer;
 * interfaces here keep the engine, tools and knowledge agents decoupled.
 */
public interface AgentRuntimeSupport {

    // ---- skills -----------------------------------------------------------------
    /** List skill names with descriptions. */
    List<Map<String, Object>> listSkills();

    /** Full markdown content of one skill, or null. */
    String loadSkill(String name);

    // ---- memory -----------------------------------------------------------------
    /** Save a durable fact (dedupe/update semantics). Returns the entry map. */
    Map<String, Object> memorySave(String content, List<String> tags, String sessionId, String missionTitle);

    /** Recent memories, short ids, scoped to the opened session's folder. */
    List<Map<String, Object>> memoryList(String sessionId);

    /** Every memory in the store, unfiltered - for the management panes, which
     *  audit and edit across folders; the agent's own view is memoryList. */
    List<Map<String, Object>> memoryListAll();

    /** Removes every memory a deleted mission saved, so context of a dead
     *  mission cannot leak into the prompts of new ones. */
    int memoryDeleteByMission(String missionId);

    /** Delete by id (accepts short prefix). Returns true when something was removed. */
    boolean memoryDelete(String id);

    /** The budgeted prompt block injected into NEW missions, scoped to the
     *  opened session's folder. */
    String memoryForPrompt(String sessionId);

    // ---- rag ----------------------------------------------------------------------
    /** Semantic search; empty list when no store is configured. */
    List<Map<String, Object>> ragSearch(String query, int k);

    // ---- subagents -----------------------------------------------------------------
    /** Names of available subagents (builtins first, then installed). */
    List<String> subagentNames();

    /** true when the name resolves. */
    boolean hasSubagent(String name);

    /** The resolved spec: systemPrompt, tools (allowlist), exec overrides (temperature/maxIterations/timeoutMin). */
    Map<String, Object> subagentSpec(String name);

    /**
     * Run the named subagent on a real child session and block until terminal.
     * Returns {sessionId, report, status}. The caller's abort propagates as the
     * child's stop; timeoutMin stops + partial report.
     */
    Map<String, Object> dispatchSubagent(String name, String task, String parentSessionId,
                                         barfsuite.ai.AiApi.AbortHandle parentAbort, long timeoutMin);

    // ---- AI settings (for the composer + provider pickers) ----------------------------
    /** The currently enabled providers (settings store). */
    List<barfsuite.ai.AiTypes.Provider> enabledProviders();

    /** Default provider id (first enabled, or the remembered choice). */
    String defaultProviderId();
}
