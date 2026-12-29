package barfsuite.agent;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * All-sessions facade:
 * SessionManager's public surface. The ENGINE agent implements both the facade
 * and the per-session manager; the UI consumes exactly these signatures.
 */
public interface AgentSessionService {

    /** Create a live session; returns its id. */
    String create(AgentSessionConfig cfg);

    /** Hydrate a persisted (historical) session; null when the id is unknown/invalid. */
    AgentSessionManager open(String id);

    /** The live manager for a session, or null. */
    AgentSessionManager live(String id);

    /** Session rows for the sidebar: id, title, createdAt, liveStatus, mode, isAgent, project? */
    List<Map<String, Object>> list();

    void rename(String id, String title);

    /** Deletes the session's JSONL + index entry (never touches traffic/issues). */
    void delete(String id);

    /** Same, executed off the EDT; {@code onDone} fans back on the event thread. */
    default void delete(String id, Runnable onDone) { delete(id); }

    /**
     * "Limpar chat": wipes a mission's transcript (persisted JSONL + engine
     * memory + EventStore window) while KEEPING the mission itself (id, title,
     * config, sidebar row). Refuses while a turn is running - the operator
     * stops it first.
     */
    void clearChat(String id);

    /** Same, executed off the EDT; {@code onDone} fans back on the event thread. */
    default void clearChat(String id, Runnable onDone) { clearChat(id); }

    /** Events for a session (live or historical), oldest first - UI replay. */
    List<AgentEventModel.SessionEvent> events(String id);

    /** The tool catalog the UI shows when configuring subagents/playbooks: name/description/spec. */
    List<Map<String, Object>> toolCatalog();

    /** Persist pending index writes and release resources (called on app quit). */
    void flush();

    /** The tool call observation budget, shared by pipeline + engine. */
    int defaultMaxOutputBytes();

    /**
     * Per-session engine. Public surface the UI and the subagent runner use.
     */
    interface ManagerAccess {
        String id();
        AgentSessionConfig config();
        boolean isBusy();

        /**
         * Operator message. Admission machine: free →
         * startNow; busy → queue (drains only at turn terminal). Returns an ack
         * map: admitted ("startNow"|"queue"), fallbackReasonCode?, steerState?.
         */
        Map<String, Object> send(String text);

        /** Steer/guide during an active turn (injected at the loop boundary). */
        void steer(String text);

        /**
         * The operator pulls a queued message back out (the queue card's ✕).
         * Emits QUEUE_UPDATED; false when the id is unknown or already promoted.
         */
        boolean removeQueued(String queueItemId);

        /** Respond to a permission request or elicitation. */
        void respond(String json);

        /** Abort the active turn. */
        void stop();

        /** Change mode mid-session (refused mid-turn). Returns the new config. */
        AgentSessionConfig setMode(SessionMode mode);

        /** Live event subscription (thread-safe; events arrive on background threads). Returns the unsubscribe handle. */
        Runnable subscribe(Consumer<AgentEventModel.SessionEvent> listener);

        /** Full event replay, oldest first. */
        List<AgentEventModel.SessionEvent> events();

        /** State for the UI: liveStatus, pendingInteractions, queue, lastUsage. */
        Map<String, Object> snapshot();
    }
}
