package barfsuite.agent;

import barfsuite.ai.AiApi;
import barfsuite.ai.AiTypes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Per-session agent engine. Behaviors:
 *
 * - <b>Delivery with the host's decision</b>: admission machine startNow | queue |
 *   guide (steer) with fallbackReasonCode when the request degrades.
 * - <b>Queue with reservation</b>: queued items are promoted to a turn only after
 *   the current turn's terminal, in the turn's finally (zombie guards included).
 * - <b>Steer as state</b>: sending during an active turn injects at the loop
 *   boundary; the UI sees submitting → steering → guided | fellBack.
 * - <b>Declarative permission</b>: permission.lifecycle requested → wait →
 *   resolved/denied; allow-always lives in the session's allowAlways set.
 * - <b>2-pass elicitation</b>: the gate blocks until the operator answers.
 * - <b>One terminal per turn</b>: turn.terminal with a single status; the queue
 *   drains only afterwards (never concurrently).
 * - Incremental thought/final extraction during streaming, GLM reasoning-channel
 *   rescue, finishReason 'length' budget doubling, 3-stage anti-circle engine,
 *   early-final nudge, consecutive stall limit, context compaction and message
 *   normalization (Anthropic 400 guards), network retry with backoff.
 */
public final class AgentSessionManager implements AgentSessionService.ManagerAccess {

    // ── tunables ─────────────────────────────────────────────────────────────
    static final int JSON_RETRY_LIMIT = 2;
    /**
     * OUTPUT token ceiling of the turn: the provider's reasoning (GLM/DeepSeek
     * thinking) consumes from this ceiling BEFORE the protocol JSON is born -
     * with a tight ceiling the answer arrives with ~8k tokens of reasoning and
     * empty content. It is a ceiling, not a target: only what is used is paid.
     */
    static final int AGENT_MAX_TOKENS = 16_384;
    /** Absolute budget ceiling (doubles on each length-cut retry, never beyond). */
    static final int AGENT_MAX_TOKENS_CAP = 65_536;
    /** Early finals (conclusion with no action) tolerated before accepting. */
    static final int EARLY_FINAL_LIMIT = 2;
    /** Approximate ceiling of the context sent to the provider (chars ≈ tokens/4). */
    static final int CONTEXT_MAX_CHARS = 120_000;
    /** Whole-request ceiling (connection + prefill + stream) in agent mode. */
    static final long AGENT_TIMEOUT_MS = 240_000;
    /** End-of-context window that is never compacted (current iteration + recents). */
    static final int CONTEXT_TAIL = 12;

    /** Direct-chat persona line. */
    public static final String DIRECT_CHAT_LINE =
            "You are the Barf Suite assistant, a pentest tool. Reply in the language the operator writes in - straight to the point.";

    // ── runtime state ─────────────────────────────────────────────────────────
    private final String id;
    private final AgentEventStore store;
    private final AgentHosts hosts;
    private final AgentRuntimeSupport support;
    /** name → registered tool (FULL registry; the allowlist is config.tools). */
    private final Map<String, AgentPipeline.RegisteredTool> catalog;
    private final Object lock = new Object();
    private volatile AgentSessionConfig config;
    private final List<Map<String, Object>> messages = new ArrayList<>();
    private final List<QueueItem> queue = new ArrayList<>();
    private volatile TurnHandle activeTurn;
    /** Every operator interjection waiting for the loop boundary - the
     *  operator can steer as many times as they like; nothing is dropped. */
    private final java.util.ArrayDeque<SteerPending> steerQueue = new java.util.ArrayDeque<>();
    /** True while the turn is inside the provider's call: a steer then cancels
     *  the call instead of waiting for it to come back on its own. */
    private volatile boolean awaitingModel;
    private final Map<String, PendingInteraction> pending = new ConcurrentHashMap<>();
    private final Set<String> allowAlways = ConcurrentHashMap.newKeySet();
    private volatile long createdAt;
    private volatile long updatedAt;
    private volatile boolean destroyed;
    private final CopyOnWriteArrayList<Consumer<AgentEventModel.SessionEvent>> uiListeners = new CopyOnWriteArrayList<>();
    // usage accumulated during the current turn (single turn thread)
    private long turnInputTokens;
    private long turnOutputTokens;
    private int turnToolCalls;
    private volatile long lastInputTokens;
    private volatile long lastOutputTokens;
    // A11 session meter: in/out tokens accumulated across the session's turns
    // (provider counts when the provider sends them) - the per-session counter.
    private volatile long sessionInputTokens;
    private volatile long sessionOutputTokens;

    /** One queued composer item. */
    private static final class QueueItem {
        final String queueItemId;
        final String sourceCommandId;
        final String text;
        final boolean steer;

        QueueItem(String queueItemId, String sourceCommandId, String text, boolean steer) {
            this.queueItemId = queueItemId;
            this.sourceCommandId = sourceCommandId;
            this.text = text;
            this.steer = steer;
        }
    }

    private record SteerPending(String text, String sourceCommandId, String queueItemId) {}

    /** Interjections waiting for one boundary: beyond this they queue as turns. */
    static final int STEER_QUEUE_CAP = 12;
    /** One interjection is folded into the context at most this long. */
    static final int STEER_FOLD_MAX = 4_000;

    /** Abort handle shared by the AI layer and the tool pipeline (same shape). */
    private static final class TurnAbort implements AiApi.AbortHandle, AgentPipeline.AiApiAbort {
        private volatile boolean done;
        private volatile boolean stopFlag;
        private volatile boolean steerCut;

        @Override public void abort() { done = true; }
        @Override public boolean aborted() { return done; }
        /** The operator pressed stop: the turn ends. */
        void stop() { stopFlag = true; done = true; }
        boolean stopped() { return stopFlag; }
        /** Cancels the model call in flight so the interjection is answered now;
         *  the turn carries on at the boundary with the interjection inside. */
        void abortForSteer() { steerCut = true; done = true; }
        boolean steerCut() { return steerCut; }
        void clearSteerCut() { steerCut = false; done = false; }
    }

    private record TurnHandle(String turnId, TurnAbort abort) {}

    /** An operator response waiting to be delivered to a gate. */
    private record RespondInput(String requestId, String action, Map<String, String> answers,
                                String reason, boolean alwaysAllow) {}

    /** A pending interaction held as a latch + result slot. */
    private static final class PendingInteraction {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile RespondInput result;

        void complete(RespondInput r) {
            result = r;
            latch.countDown();
        }
    }

    /**
     * Mutable per-attempt stream state. A retry re-streams from zero: reusing
     * the partId concatenated the previous answer into the draft and the rawAcc
     * mixed two JSONs in the incremental parser (Frankenstein on the panel and
     * in the persisted message).
     */
    private static final class AttemptCtx {
        final String rpid;
        final String tpid;
        final String ptid;
        final StringBuilder streamedThought = new StringBuilder();
        final StringBuilder rawAcc = new StringBuilder();
        final int[] protoLen = {0, 0}; // [thoughtLen, finalLen]
        final String[] protoSeen = {""};
        boolean sawStreaming;

        AttemptCtx(String assistantId, int attempt) {
            this.rpid = AgentEventStore.newId("part");
            this.tpid = attempt == 0 ? assistantId + "-proto-final" : assistantId + "-proto-final-a" + attempt;
            this.ptid = attempt == 0 ? assistantId + "-proto-thought" : assistantId + "-proto-thought-a" + attempt;
        }
    }

    public AgentSessionManager(String id, AgentSessionConfig config, AgentEventStore store,
                               AgentHosts hosts, AgentRuntimeSupport support,
                               Map<String, AgentPipeline.RegisteredTool> catalog) {
        this.id = id;
        this.config = config;
        this.store = store;
        this.hosts = hosts;
        this.support = support;
        this.catalog = catalog;
        long now = System.currentTimeMillis();
        this.createdAt = now;
        this.updatedAt = now;
    }

    // ── session surface ───────────────────────────────────────────────────────

    @Override public String id() { return id; }

    @Override public AgentSessionConfig config() { return config; }

    @Override public boolean isBusy() { return activeTurn != null; }

    public long createdAt() { return createdAt; }

    public long updatedAt() { return updatedAt; }

    public int pendingInteractions() { return pending.size(); }

    /** Renames the mission (UI: double click on the task list). */
    public void rename(String title) {
        synchronized (lock) {
            config = config.withTitle(title);
            updatedAt = System.currentTimeMillis();
        }
    }

    /** Swaps the session mode (composer pill). Refused mid-turn per the contract. */
    @Override
    public AgentSessionConfig setMode(SessionMode mode) {
        synchronized (lock) {
            if (activeTurn != null) {
                throw new IllegalStateException("Wait for the current turn to finish before changing the mission mode.");
            }
            config = config.withMode(mode);
            return config;
        }
    }

    /** Replaces the whole config (chat → agent promotion). Refused mid-turn. */
    public AgentSessionConfig replaceConfig(AgentSessionConfig next) {
        synchronized (lock) {
            if (activeTurn != null) {
                throw new IllegalStateException("Wait for the current turn to finish before changing the mission configuration.");
            }
            config = next;
            updatedAt = System.currentTimeMillis();
            return config;
        }
    }

    @Override
    public Runnable subscribe(Consumer<AgentEventModel.SessionEvent> listener) {
        uiListeners.add(listener);
        return () -> uiListeners.remove(listener);
    }

    @Override
    public List<AgentEventModel.SessionEvent> events() {
        return store.replay(id);
    }

    // ── send / queue / steer ──────────────────────────────────────────────────

    @Override
    public Map<String, Object> send(String text) {
        return admit(text, null, false);
    }

    /** Send input with the delivery/steer decision, for callers that need it. */
    public Map<String, Object> send(String text, String delivery, boolean steer) {
        return admit(text, delivery, steer);
    }

    /** Steer/guide during an active turn (injected at the loop boundary). */
    @Override
    public void steer(String text) {
        admit(text, "guide", true);
    }

    /**
     * Admission machine (COMPOSER-SPEC §2): auto → the host decides; steer
     * requires an active turn; queue only makes sense when busy.
     */
    private Map<String, Object> admit(String text, String requested, boolean steerReq) {
        final Map<String, Object> ack;
        final String admission;
        final QueueItem item;
        final boolean[] steerEmit = {false};
        synchronized (lock) {
            if (destroyed) throw new IllegalStateException("The mission has been closed.");
            updatedAt = System.currentTimeMillis();
            String sourceCommandId = AgentEventStore.newId("cmd");
            String queueItemId = AgentEventStore.newId("q");
            boolean busy = activeTurn != null;

            String fallbackReasonCode = null;
            String steerState = "notRequested";
            if (busy && (steerReq || "guide".equals(requested))) {
                // The turn accepts every interjection: each one waits in the
                // steer queue and is injected at the next loop boundary, in
                // the order the operator sent them. A flood past the cap
                // degrades to queued turns instead of bloating one context
                // window past the provider's limits - nothing is dropped.
                admission = steerQueue.size() < STEER_QUEUE_CAP ? "guide" : "queue";
                steerState = "guide".equals(admission) ? "submitting" : "queued";
                if ("queue".equals(admission)) fallbackReasonCode = "steer_queue_full";
            } else if (!busy && !"queue".equals(requested)) {
                admission = "startNow";
            } else if (busy) {
                admission = "queue";
                if ("startNow".equals(requested)) fallbackReasonCode = "turn_active";
            } else {
                admission = "startNow";
            }

            ack = new LinkedHashMap<>();
            ack.put("sessionId", id);
            ack.put("sourceCommandId", sourceCommandId);
            ack.put("queueItemId", queueItemId);
            ack.put("admission", admission); // ack field name
            ack.put("admitted", admission);  // contract alias ("admitted: startNow|queue")
            if (fallbackReasonCode != null) ack.put("fallbackReasonCode", fallbackReasonCode);
            ack.put("dispatchState", "queue".equals(admission) ? "queued" : "admitted");
            ack.put("steerState", steerState);
            if ("queue".equals(admission)) ack.put("queuePosition", queue.size());

            item = new QueueItem(queueItemId, sourceCommandId, text, steerReq);
            if ("guide".equals(admission)) {
                steerQueue.add(new SteerPending(text, sourceCommandId, queueItemId));
            } else if ("queue".equals(admission)) {
                queue.add(item);
            }
            // The submitting event is written INSIDE the lock: the JSONL seq
            // must follow the real queue order, or a replay resurrects a steer
            // the boundary already consumed (and drops one that is pending).
            if ("guide".equals(admission)) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("kind", AgentEventModel.TURN_STEER);
                d.put("state", "submitting");
                d.put("text", text);
                d.put("sourceCommandId", item.sourceCommandId);
                TurnHandle at = activeTurn;
                if (at != null) d.put("turnId", at.turnId());
                // A model call in flight is cancelled: the interjection is folded
                // in at the boundary the abort opens, so the operator is answered
                // now instead of after a call that may run for minutes.
                if (at != null && awaitingModel) at.abort().abortForSteer();
                storeAppend(d);
                steerEmit[0] = true;
            }
        }
        // side effects after the lock: the queue snapshot refresh
        if (steerEmit[0] || "queue".equals(admission)) emitQueueSnapshot();
        else {
            // startNow: promoted immediately.
            promoteTurn(item);
        }
        return ack;
    }

    /** Whether a turn is running right now (clear-chat rejects while this is true). */
    public synchronized boolean busy() {
        return activeTurn != null;
    }

    /** Interrupts the active turn (terminal 'interrupted' is emitted by the loop). */
    @Override
    public void stop() {
        stopActive();
    }

    /** true when an active turn was aborted (extras for callers that need it). */
    public boolean stopActive() {
        List<PendingInteraction> waiting;
        synchronized (lock) {
            TurnHandle at = activeTurn;
            if (at == null) return false;
            at.abort().stop();
            waiting = new ArrayList<>(pending.values());
            pending.clear();
        }
        for (PendingInteraction p : waiting) p.complete(null); // wake gates; they see the abort
        return true;
    }

    /** Answers a pending interaction (permission or elicitation). JSON body: */
    @Override
    public void respond(String json) {
        Map<String, Object> m = AgentJson.parseObject(json);
        if (m == null) return;
        String requestId = m.get("requestId") instanceof String s ? s : null;
        String action = m.get("action") instanceof String s ? s : null;
        if (requestId == null || action == null) return;
        Map<String, String> answers = null;
        if (m.get("answers") instanceof Map<?, ?> am) {
            answers = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : am.entrySet()) {
                answers.put(String.valueOf(e.getKey()), e.getValue() == null ? null : String.valueOf(e.getValue()));
            }
        }
        String reason = m.get("reason") instanceof String s ? s : null;
        boolean alwaysAllow = Boolean.TRUE.equals(m.get("alwaysAllow"));
        respondTo(new RespondInput(requestId, action, answers, reason, alwaysAllow));
    }

    /** true when a pending interaction was resolved. */
    public boolean respondTo(RespondInput input) {
        PendingInteraction p;
        synchronized (lock) {
            p = pending.remove(input.requestId());
        }
        if (p == null) return false;
        p.complete(input);
        return true;
    }

    /**
     * "Clear chat": wipes the conversation - the engine's LLM memory
     * ({@code messages}), queue, steer and the EventStore window - while
     * KEEPING the mission itself (id, config, title). A busy turn refuses (the
     * operator stops it first: with a turn active, pending interactions exist
     * and a late turn.finally would still write facts). The host unlinks the
     * persisted JSONL right after; the next send starts a fresh conversation
     * in the same mission. NOT destroyed - the session stays usable.
     */
    public void clearConversation() {
        List<PendingInteraction> waiting;
        synchronized (lock) {
            if (activeTurn != null) {
                throw new IllegalStateException(
                        "A turn is running - stop it before clearing the chat.");
            }
            waiting = new ArrayList<>(pending.values());
            pending.clear();
            messages.clear();
            queue.clear();
            steerQueue.clear();
            // the meter counts a conversation, not a mission - a wipe restarts it
            sessionInputTokens = 0;
            sessionOutputTokens = 0;
            // inside the lock: a send() that promotes queued work right after the
            // synchronized block must not race the event-store drop
            store.drop(id);
        }
        for (PendingInteraction p : waiting) {
            p.complete(new RespondInput("", "cancel", null, null, false));
        }
    }

    /**
     * Clears the session from memory (messages + events). Aborts the active
     * turn, resolves pending interactions as cancel and kills queue/steer - the
     * aborted turn must not drain the queue in its finally and PROMOTE new work
     * against a runtime that left the map (zombie guard).
     */
    public void destroy() {
        List<PendingInteraction> waiting;
        synchronized (lock) {
            destroyed = true;
            TurnHandle at = activeTurn;
            if (at != null) at.abort().abort();
            waiting = new ArrayList<>(pending.values());
            pending.clear();
            queue.clear();
            steerQueue.clear();
            uiListeners.clear();
        }
        for (PendingInteraction p : waiting) {
            p.complete(new RespondInput("", "cancel", null, null, false));
        }
        store.drop(id);
    }

    private void emitQueueSnapshot() {
        synchronized (lock) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("kind", AgentEventModel.QUEUE_UPDATED);
            List<Object> q = new ArrayList<>();
            for (int i = 0; i < queue.size(); i++) {
                QueueItem qi = queue.get(i);
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("queueItemId", qi.queueItemId);
                e.put("text", qi.text);
                e.put("position", i);
                q.add(e);
            }
            d.put("queue", q);
            TurnHandle at = activeTurn;
            if (at != null) d.put("activeTurnId", at.turnId());
            storeAppend(d);
        }
    }

    // ── turn promotion ────────────────────────────────────────────────────────

    private void promoteTurn(QueueItem item) {
        final Thread t;
        synchronized (lock) {
            if (destroyed) return; // zombie guard: never promote work on a dead runtime
            if (activeTurn != null) {
                // Double promotion protection (explicit reservation).
                boolean inQueue = false;
                for (QueueItem q : queue) {
                    if (q.queueItemId.equals(item.queueItemId)) { inQueue = true; break; }
                }
                if (!inQueue) queue.add(item);
                return;
            }
            String turnId = AgentEventStore.newId("turn");
            TurnAbort abort = new TurnAbort();
            activeTurn = new TurnHandle(turnId, abort);
            t = new Thread(() -> runPromoted(turnId, abort, item), "barfsuite-agent-" + id);
            t.setDaemon(true);
        }
        t.start();
    }

    private void runPromoted(String turnId, TurnAbort abort, QueueItem item) {
        Map<String, Object> terminal = null;
        try {
            terminal = runTurn(abort, turnId, item);
        } finally {
            synchronized (lock) {
                activeTurn = null;
                updatedAt = System.currentTimeMillis();
            }
            // Session destroyed mid-turn (delete/close): never promote the next
            // item against a runtime that left the map - without this guard the
            // zombie turn is reborn and emits ghost events on the deleted session.
            if (destroyed) return;
            // OPERATOR STOP PARKS THE QUEUE: when the operator interrupts the
            // turn, promoting the next queued item would restart the agent the
            // instant the stop landed - from the operator's side, stop never
            // worked. The queue stays parked (the queue card still shows the
            // items); sending a new message resumes the drain, exactly like
            // a fresh terminal would.
            boolean stopped = terminal != null
                    && AgentEventModel.TT_INTERRUPTED.equals(String.valueOf(terminal.get("status")));
            QueueItem next = null;
            if (!stopped) {
                synchronized (lock) {
                    next = queue.isEmpty() ? null : queue.remove(0);
                }
            }
            emitQueueSnapshot();
            if (next != null) promoteTurn(next);
        }
    }

    /**
     * A12 post-crash queue: the app can die with queued items whose facts stay
     * on disk - the rehydrated mission would hold them forever (the process
     * that would run them is gone). The host calls this after hydration: the
     * head item is promoted so the queue resumes processing exactly like a
     * terminal's finally would. No-op when a turn is live, the session was
     * destroyed or the queue is empty.
     */
    public void resumeQueueAfterRecovery() {
        QueueItem next;
        synchronized (lock) {
            if (destroyed || activeTurn != null || queue.isEmpty()) return;
            next = queue.remove(0);
        }
        emitQueueSnapshot();
        promoteTurn(next);
    }

    /**
     * The operator pulls a queued message back out (the queue card's ✕). Same
     * lock and same queue-snapshot emission as the terminal's internal drain;
     * the QUEUE_UPDATED event persists the shorter queue and rebuilds the UI
     * card. False when the id is unknown (already promoted or gone) or the
     * mission was closed - never an error, the card just stays as it is.
     */
    @Override
    public boolean removeQueued(String queueItemId) {
        if (queueItemId == null || queueItemId.isBlank()) return false;
        boolean removed;
        synchronized (lock) {
            if (destroyed) return false;
            removed = queue.removeIf(q -> q.queueItemId.equals(queueItemId));
        }
        if (removed) emitQueueSnapshot();
        return removed;
    }

    private Map<String, Object> runTurn(TurnAbort abort, String turnId, QueueItem item) {
        boolean isAgentMode = !config.tools().isEmpty();
        final String scid = item.sourceCommandId;
        final long turnStart = System.currentTimeMillis();
        synchronized (lock) {
            turnInputTokens = 0;
            turnOutputTokens = 0;
            turnToolCalls = 0;
        }

        Map<String, Object> started = new LinkedHashMap<>();
        started.put("kind", AgentEventModel.TURN_STARTED);
        started.put("goal", item.text);
        storeAppend(withTurn(started, turnId, scid));

        // Operator message.
        Map<String, Object> userMsg = newMessage("user", item.text);
        synchronized (lock) {
            messages.add(userMsg);
        }
        storeAppend(withTurn(messageAppended(userMsg), turnId, scid));

        String status;
        String error = null;
        try {
            Map<String, Object> terminal = isAgentMode
                    ? runAgentTurn(abort, turnId, scid, item)
                    : runDirectTurn(abort, turnId, scid);
            status = (String) terminal.get("status");
            error = (String) terminal.get("error");

            // Interjections that did not make it into the turn → back to the
            // queue, in the order they arrived, so nothing is ever dropped.
            java.util.List<SteerPending> left;
            synchronized (lock) {
                left = new java.util.ArrayList<>(steerQueue);
                steerQueue.clear();
            }
            for (SteerPending sp : left) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("kind", AgentEventModel.TURN_STEER);
                d.put("state", "fellBack");
                d.put("sourceCommandId", sp.sourceCommandId());
                storeAppend(withTurn(d, turnId, scid));
                synchronized (lock) {
                    queue.add(new QueueItem(sp.queueItemId(), sp.sourceCommandId(), sp.text(), false));
                }
            }
            if (!left.isEmpty()) emitQueueSnapshot();
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("kind", AgentEventModel.TURN_TERMINAL);
            t.put("status", status);
            if (error != null) t.put("error", error);
            long durationMs = System.currentTimeMillis() - turnStart;
            synchronized (lock) {
                t.put("tokenCount", turnInputTokens + turnOutputTokens);
                t.put("toolCallCount", turnToolCalls);
                lastInputTokens = turnInputTokens;
                lastOutputTokens = turnOutputTokens;
            }
            t.put("durationMs", durationMs);
            storeAppend(withTurn(t, turnId, scid));
            return t;
        } catch (Throwable err) {
            // Errors too (OOM, stack overflow): without a terminal event the
            // session would sit "busy" forever. The terminal goes out first,
            // then the Error is rethrown so the thread still dies loudly.
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("kind", AgentEventModel.TURN_TERMINAL);
            if (abort.aborted()) {
                t.put("status", AgentEventModel.TT_INTERRUPTED);
            } else {
                t.put("status", AgentEventModel.TT_FAILED);
                t.put("error", err.getMessage() != null ? err.getMessage() : String.valueOf(err));
            }
            storeAppend(withTurn(t, turnId, scid));
            if (err instanceof Error e) throw e;
            return t;
        }
    }

    private static Map<String, Object> term(String status, String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        if (error != null) m.put("error", error);
        return m;
    }

    // ── direct chat turn (real streaming) ─────────────────────────────────────

    private Map<String, Object> runDirectTurn(TurnAbort abort, String turnId, String scid) {
        AgentSessionConfig cfg = config;
        String assistantId = AgentEventStore.newId("msg");
        String textPartId = AgentEventStore.newId("part");
        String thoughtPartId = AgentEventStore.newId("part");
        StringBuilder textPart = new StringBuilder();
        StringBuilder thoughtPart = new StringBuilder();
        long startedAt = System.currentTimeMillis();

        List<String> sysParts = new ArrayList<>();
        if (cfg.systemPrompt() != null && !cfg.systemPrompt().isEmpty()) sysParts.add(cfg.systemPrompt());
        sysParts.add(DIRECT_CHAT_LINE);

        List<AiTypes.LlmMessage> llm = new ArrayList<>();
        llm.add(new AiTypes.LlmMessage("system", String.join("\n\n", sysParts)));
        List<Map<String, Object>> msgsCopy;
        synchronized (lock) {
            msgsCopy = new ArrayList<>(messages);
        }
        for (Map<String, Object> m : msgsCopy) {
            llm.add(new AiTypes.LlmMessage((String) m.get("role"), (String) m.get("content")));
        }

        evStatus(turnId, scid, AgentEventModel.MR_STARTED, null, null, null);

        // A11 meter: the exact request payload, estimated at chars/4 - the
        // USAGE_DELTA carries it so the panel can show the context in use even
        // when the provider sends no usage counts.
        List<AiTypes.LlmMessage> req = normalizeLlmMessages(compactForContext(llm));
        long reqTokens = AiTypes.estimateTokens(req);

        AiTypes.StreamResult usage = null;
        RuntimeException failure = null;
        // A10: retryable failures (429/5xx/connection) retry before the first
        // streamed byte; once a chunk arrived the response is already in
        // progress and is never repeated (the partial text attaches below).
        for (int attempt = 0; attempt < AiTypes.RETRY_MAX_ATTEMPTS; attempt++) {
            RuntimeException err = null;
            try {
                // The abort gate: the stream carries the turn's abort handle - the
                // "stop" guarantee layer so the interrupted terminal ALWAYS exits.
                usage = AiApi.chatStream(cfg.provider(), req,
                        new AiTypes.StreamOptions(cfg.temperature(), AGENT_MAX_TOKENS, 180_000L),
                        chunk -> {
                            if (abort.aborted()) return;
                            if (AgentEventModel.CH_THOUGHT.equals(chunk.channel())) {
                                boolean first = thoughtPart.length() == 0;
                                thoughtPart.append(chunk.delta());
                                evStreamChunk(turnId, scid, AgentEventModel.CH_THOUGHT, chunk.delta(),
                                        first, assistantId, thoughtPartId);
                            } else {
                                boolean first = textPart.length() == 0;
                                textPart.append(chunk.delta());
                                evStreamChunk(turnId, scid, AgentEventModel.CH_TEXT, chunk.delta(),
                                        first, assistantId, textPartId);
                            }
                        }, abort);
            } catch (RuntimeException e) {
                err = e;
            }
            // An HTTP 200 that delivered nothing (no chunk, no content, no
            // reasoning) is how providers answer under overload/rate limiting:
            // treat it as a retryable failure instead of an empty success.
            if (err == null && textPart.length() == 0 && thoughtPart.length() == 0
                    && isEmptyStreamResult(usage)) {
                err = new EmptyResponseError(providerIdOf(cfg));
            }
            if (err == null) {
                failure = null;
                break;
            }
            usage = null;
            failure = err;
            if (abort.aborted()) break;
            if (!streamRetryAllowed(attempt, err, textPart.length() > 0 || thoughtPart.length() > 0)) break;
            long retryDelayMs = streamRetryDelayMillis(attempt, err);
            evStatus(turnId, scid, AgentEventModel.MR_RETRY, attempt + 1, (int) retryDelayMs,
                    err.getMessage() != null ? err.getMessage() : String.valueOf(err));
            barfsuite.core.Debug.log("ai '" + providerIdOf(cfg) + "' stream failed (" + failureClass(err)
                    + ") - attempt " + (attempt + 2) + "/" + AiTypes.RETRY_MAX_ATTEMPTS
                    + " in " + retryDelayMs + "ms");
            delay(retryDelayMs, abort);
        }

        if (abort.aborted() || failure != null) {
            // Failure/abort with a partial stream: attach what came (same
            // treatment for both) - the operator does not lose text already read live.
            attachPartialMessage(assistantId, thoughtPart, thoughtPartId, textPart, textPartId,
                    cfg.model(), startedAt);
            if (abort.aborted()) return term(AgentEventModel.TT_INTERRUPTED, null);
            return term(AgentEventModel.TT_FAILED, terminalStreamFailure(failure));
        }

        evUsage(turnId, scid, usage, reqTokens);
        evStatus(turnId, scid, AgentEventModel.MR_COMPLETED, null, null, null);

        // Channel rescue (GLM reasoning-only): whole answer on the reasoning
        // channel with empty content - the useful text IS the reasoning; without
        // this the operator sees only the "thinking" bubble and no answer.
        if (textPart.length() == 0 && thoughtPart.length() > 0) {
            textPart.append(thoughtPart);
            thoughtPart.setLength(0);
        }

        List<Map<String, Object>> parts = new ArrayList<>();
        if (thoughtPart.length() > 0) parts.add(textPartMap("reasoning", thoughtPartId, thoughtPart.toString()));
        if (textPart.length() > 0) parts.add(textPartMap("text", textPartId, textPart.toString()));
        Map<String, Object> msg = finishMessage(assistantId, parts, false, false,
                System.currentTimeMillis() - startedAt, cfg.model());
        synchronized (lock) {
            messages.add(msg);
        }
        storeAppend(withTurn(messageAppended(msg), turnId, scid));
        return term(AgentEventModel.TT_SUCCESS, null);
    }

    private void attachPartialMessage(String assistantId, StringBuilder thoughtPart, String thoughtPartId,
                                      StringBuilder textPart, String textPartId, String model, long startedAt) {
        // The same channel rescue the success path applies (GLM
        // reasoning-only): an interrupted turn whose answer sits on the
        // reasoning channel must keep it as the message text, not bury it in
        // a thinking body the transcript renders collapsed.
        if (textPart.length() == 0 && thoughtPart.length() > 0) {
            textPart.append(thoughtPart);
            thoughtPart.setLength(0);
        }
        if (textPart.length() > 0 || thoughtPart.length() > 0) {
            List<Map<String, Object>> parts = new ArrayList<>();
            if (thoughtPart.length() > 0) parts.add(textPartMap("reasoning", thoughtPartId, thoughtPart.toString()));
            if (textPart.length() > 0) parts.add(textPartMap("text", textPartId, textPart.toString()));
            Map<String, Object> msg = finishMessage(assistantId, parts, true, false,
                    System.currentTimeMillis() - startedAt, model);
            synchronized (lock) {
                messages.add(msg);
            }
            storeAppend(messageAppended(msg));
        }
    }

    // ── A10 stream retry decision ──────────────────────────────────────────────

    /**
     * Can this failed stream attempt try again? Only a response that NEVER
     * started (no chunk arrived) is retried - after the first SSE byte the
     * answer is already in progress and repeating it would duplicate text.
     * Auth/contract 4xx never improve; the budget caps at
     * {@link AiTypes#RETRY_MAX_ATTEMPTS} total attempts.
     */
    static boolean streamRetryAllowed(int failedAttemptIndex, RuntimeException err, boolean streamedAny) {
        if (streamedAny) return false;
        if (err instanceof AiTypes.AiError ae && !ae.retryable()) return false;
        return failedAttemptIndex + 1 < AiTypes.RETRY_MAX_ATTEMPTS;
    }

    /** Status class for the retry log line - no response body, no keys. */
    private static String failureClass(RuntimeException err) {
        return err instanceof AiTypes.AiError ae && ae.status != null ? "HTTP " + ae.status : "connection failure";
    }

    /**
     * A stream that completed with NOTHING: no content, no reasoning, no tool
     * calls. Providers under overload/rate limiting answer this way - a 200
     * whose body closes before any delta. It is not a success and it is not
     * "the model did not respond": it is a before-first-byte failure, retried
     * through the same streamRetryAllowed gate and budget as any other.
     */
    static boolean isEmptyStreamResult(AiTypes.StreamResult r) {
        return r == null
                || ((r.content() == null || r.content().trim().isEmpty())
                        && (r.reasoning() == null || r.reasoning().trim().isEmpty())
                        && r.toolCalls().isEmpty());
    }

    /**
     * Retry wait of one failed stream attempt: the shared backoff (the
     * server's Retry-After honored). An EMPTY response takes the same 8s
     * floor a 429 without Retry-After gets - the empty 200 is the overload
     * signature and must ride out the rate window too.
     */
    static long streamRetryDelayMillis(int failedAttemptIndex, RuntimeException err) {
        long ms = AiTypes.retryDelayMillis(failedAttemptIndex,
                err instanceof AiTypes.AiError ae ? ae : null);
        if (err instanceof EmptyResponseError) ms = Math.max(ms, 8_000L);
        return Math.min(ms, AiTypes.RETRY_MAX_DELAY_MS);
    }

    /** What a terminal reports for a failed stream: an empty-response failure says the truth about the provider. */
    private static String terminalStreamFailure(RuntimeException err) {
        if (err instanceof EmptyResponseError e) return e.terminalMessage();
        return err.getMessage() != null ? err.getMessage() : String.valueOf(err);
    }

    /**
     * The failure raised for a provider response that carried nothing. Status
     * null - the wire said 200, there is no HTTP error class - which keeps it
     * retryable; {@link #streamRetryDelayMillis} gives its waits the 8s floor.
     */
    private static final class EmptyResponseError extends AiTypes.AiError {
        private static final long serialVersionUID = 1L;

        EmptyResponseError(String providerId) {
            super(providerId, "empty response (provider overloaded?)", null);
        }

        /** The terminal message: honest about the cause, with the way out. */
        String terminalMessage() {
            return "the provider returned empty responses (rate limit or overload)"
                    + " - try again soon or switch models";
        }
    }

    /** Some models emit the action object bare ({"tool":...}) without the
     *  {"thought","action"} wrapper - lift it into the protocol shape. */
    private static Map<String, Object> wrapBareAction(Map<String, Object> parsed) {
        if (parsed != null && !parsed.containsKey("action") && parsed.containsKey("tool")) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("thought", parsed.get("thought"));
            w.put("action", parsed);
            return w;
        }
        return parsed;
    }

    private static String providerIdOf(AgentSessionConfig cfg) {
        return cfg.provider() != null ? cfg.provider().id() : "?";
    }

    // ── agent turn (JSON protocol + tools) ────────────────────────────────────

    private Map<String, Object> runAgentTurn(TurnAbort abort, String turnId, String scid, QueueItem item) {
        AgentSessionConfig cfg = config;
        // The host pre-composes the full system prompt (persona + playbook +
        // filtered catalog + protocol); the engine uses it verbatim.
        String protocolSystem = cfg.systemPrompt() == null ? "" : cfg.systemPrompt();
        List<AiTypes.LlmMessage> llm = new ArrayList<>();
        llm.add(new AiTypes.LlmMessage("system", protocolSystem));
        List<Map<String, Object>> msgsCopy;
        synchronized (lock) {
            msgsCopy = new ArrayList<>(messages);
        }
        for (Map<String, Object> m : msgsCopy) {
            llm.add(new AiTypes.LlmMessage((String) m.get("role"), (String) m.get("content")));
        }

        int jsonRetries = 0;
        int earlyFinalRetries = 0;
        // ANTI-CIRCLE: last observation per action signature (tool|args).
        Map<String, String> lastOutputBySig = new HashMap<>();
        // Useless repetitions (same observation) per signature - 1 and 2 nudges, 3+ blocks.
        Map<String, Integer> wastedBySig = new HashMap<>();
        // Output budget of the turn - doubles on each length-cut retry.
        int turnMaxTokens = AGENT_MAX_TOKENS;
        // Actions actually executed in this turn - a final with none is conversation.
        int actionsExecuted = 0;
        // FA5 native tool calling: the session's allowlist mapped to ToolDefs.
        // Empty for stub registries/sessions without schemas - no tools go on the
        // wire and the JSON-in-text protocol stays the ONLY path. A provider that
        // rejects the definitions is handled inside the AI layer (one tools-less
        // retry, then remembered for the process).
        List<AiTypes.ToolDef> toolDefs = AgentSessionHost.toolDefsFor(cfg.tools(), catalog);

        for (int iteration = 0; iteration < cfg.maxIterations(); iteration++) {
            if (abort.aborted()) return term(AgentEventModel.TT_INTERRUPTED, null);

            String assistantId = AgentEventStore.newId("msg");
            // Deterministic partIds: the live draft and the persisted part share
            // the SAME partId - when message.appended clears the drafts, the
            // panel switches to the persisted part without flicker or duplication.
            StringBuilder reasoningText = new StringBuilder();
            StringBuilder protoThoughtText = new StringBuilder();
            StringBuilder textFinalText = new StringBuilder();
            long startedAt = System.currentTimeMillis();

            evStatus(turnId, scid, AgentEventModel.MR_STARTED, null, null, null);
            String raw = "";
            AiTypes.StreamResult streamUsage = null;
            AttemptCtx ctx = null;
            // A11 meter: the exact request payload of this iteration, estimated
            // at chars/4 - rides on the iteration's USAGE_DELTA for the panel.
            List<AiTypes.LlmMessage> req = normalizeLlmMessages(compactForContext(llm));
            long reqTokens = AiTypes.estimateTokens(req);

            // Network retry with backoff + Retry-After (reported via model.request.status).
            // The bound and streamRetryAllowed's budget check must be the SAME
            // budget: a shorter loop lets the last allowed attempt "fall out"
            // of the loop and the turn dies with a generic, misleading message.
            for (int attempt = 0; attempt < AiTypes.RETRY_MAX_ATTEMPTS; attempt++) {
                AttemptCtx a = new AttemptCtx(assistantId, attempt);
                AiTypes.StreamResult usage = null;
                RuntimeException err = null;
                try {
                    // Abort gate (turn guarantee layer - the interrupted terminal
                    // exits even if the network stack does not cancel the stream).
                    awaitingModel = true;
                    usage = AiApi.chatStream(cfg.provider(), req,
                            new AiTypes.StreamOptions(cfg.temperature(), turnMaxTokens, AGENT_TIMEOUT_MS),
                            chunk -> onAgentChunk(abort, turnId, scid, assistantId, a, chunk),
                            abort, toolDefs);
                } catch (RuntimeException e) {
                    err = e;
                } finally {
                    awaitingModel = false;
                }
                // Empty 200 under overload: same rule as the direct turn - a
                // silent response is a retryable failure, not a success.
                if (err == null && !a.sawStreaming && isEmptyStreamResult(usage)) {
                    err = new EmptyResponseError(providerIdOf(cfg));
                }
                if (err == null) {
                    streamUsage = usage;
                    ctx = a;
                    raw = usage.content();
                    break;
                }
                if (abort.steerCut()) break;   // steered mid-call: leave the retry loop and re-call with the interjection inside
                if (abort.aborted()) return term(AgentEventModel.TT_INTERRUPTED, null);
                // Same A10 rule as the direct turn (streamRetryAllowed): 4xx never
                // improves and - decisive here - a stream that already delivered
                // chunks is never repeated. The retry used to re-stream with fresh
                // attempt-scoped partIds after a mid-stream failure (idle watchdog,
                // connection drop), leaving the live partial drafts orphaned: at
                // the finalize each one became a stale, truncated "Thinking" panel.
                if (!streamRetryAllowed(attempt, err, a.sawStreaming)) {
                    return term(AgentEventModel.TT_FAILED, terminalStreamFailure(err));
                }
                // A10: exponential backoff, raised to the server's Retry-After
                // when the failed response carried it. The attempt-scoped part
                // ids mean a re-stream never duplicates what already streamed.
                int retryDelayMs = (int) streamRetryDelayMillis(attempt, err);
                evStatus(turnId, scid, AgentEventModel.MR_RETRY, attempt + 1, retryDelayMs,
                        err.getMessage() != null ? err.getMessage() : String.valueOf(err));
                delay(retryDelayMs, abort);
            }

            // A stop pressed while a steer cut was in flight wins over the cut:
            // the operator asked the turn to end, and the turn ends.
            if (abort.stopped()) return term(AgentEventModel.TT_INTERRUPTED, null);
            // The operator steered while the call was in flight: the call was cut
            // for it, the interjections fold straight into the conversation and a
            // fresh model call starts - the words never wait minutes in the queue.
            if (abort.steerCut()) {
                abort.clearSteerCut();
                drainSteerInto(llm, turnId, scid);
                continue;
            }
            if (ctx == null) { // unreachable: the last failed attempt always returns above
                return term(AgentEventModel.TT_FAILED,
                        "the provider returned no usable response after retries"
                                + " - check the provider status or switch models");
            }
            evUsage(turnId, scid, streamUsage, reqTokens);
            evStatus(turnId, scid, AgentEventModel.MR_COMPLETED, null, null, null);

            // ── FA5 NATIVE TOOL CALLS ── the provider itself returned structured
            // calls: execute them through the SAME permission/lifecycle pipeline
            // and answer with the provider-shaped follow-up (chatBody serializes
            // assistant tool_calls/tool_use + tool results per kind). When calls
            // exist the JSON-in-text protocol of THIS turn is ignored - a model
            // that answered natively does not owe the protocol JSON too. Empty
            // list (stubs, providers without tool support, no ToolDefs) leaves
            // the JSON-in-text path below completely intact.
            List<AiTypes.ToolCall> nativeCalls = streamUsage == null ? List.of() : streamUsage.toolCalls();
            if (nativeCalls != null && !nativeCalls.isEmpty()) {
                jsonRetries = 0;
                // The partial text (when the model wrote some) is displayed as
                // the iteration's assistant message; the provider reasoning rides
                // along as its own part.
                List<Map<String, Object>> parts = new ArrayList<>();
                if (ctx.streamedThought.length() > 0) {
                    parts.add(textPartMap("reasoning", ctx.rpid, ctx.streamedThought.toString()));
                }
                if (!raw.trim().isEmpty()) {
                    parts.add(textPartMap("text", ctx.tpid, raw));
                }
                Map<String, Object> assistantMsg = finishMessage(assistantId, parts, false, false,
                        System.currentTimeMillis() - startedAt, cfg.model());
                synchronized (lock) {
                    messages.add(assistantMsg);
                }
                storeAppend(withTurn(messageAppended(assistantMsg), turnId, scid));

                llm.add(new AiTypes.LlmMessage("assistant", raw, nativeCalls));
                String lastToolContent = null;
                for (AiTypes.ToolCall call : nativeCalls) {
                    actionsExecuted++;
                    String toolName = call.name() == null ? "" : call.name();
                    Map<String, Object> args = parseNativeArgs(call.argumentsJson());
                    String toolCallId = call.id() == null || call.id().isBlank()
                            ? AgentEventStore.newId("tc") : call.id();
                    // ANTI-CIRCLE: the exact same rule as the protocol path -
                    // 1st identical repetition nudges, 2nd warns, 3rd blocks.
                    String signature = toolName + "|" + AgentJson.of(args);
                    String prevOutput = lastOutputBySig.get(signature);
                    int priorWasted = wastedBySig.getOrDefault(signature, 0);
                    String observation;
                    if (prevOutput != null && priorWasted >= 2) {
                        observation = "ACTION BLOCKED (anti-loop): this identical action already ran 3+ times and the replies were IDENTICAL - "
                                + "there is no new information to extract from it. Change ONE variable (endpoint/parameter/payload/method/header), "
                                + "pivot rails (browser ↔ replay) or conclude with \"final\" reporting what you already proved.";
                        Map<String, Object> d = new LinkedHashMap<>();
                        d.put("kind", AgentEventModel.TOOL_LIFECYCLE);
                        d.put("phase", AgentEventModel.TL_FAILED);
                        d.put("toolCallId", toolCallId);
                        d.put("toolName", toolName);
                        d.put("error", "anti-loop: identical repetition blocked (same reply 2×)");
                        storeAppend(withTurn(d, turnId, scid));
                        wastedBySig.put(signature, priorWasted + 1);
                    } else {
                        observation = executeTool(toolCallId, toolName, args, abort, turnId, scid);
                        wastedBySig.put(signature, observation.equals(prevOutput) ? priorWasted + 1 : 0);
                    }
                    lastOutputBySig.put(signature, observation);
                    String content = "OBSERVATION (" + toolName + "):\n" + observation;
                    int nowWasted = wastedBySig.getOrDefault(signature, 0);
                    // Anti-loop nudges ride INSIDE the tool result: a separate
                    // user message right after the tool_result block would break
                    // the Anthropic role alternation.
                    if (nowWasted == 1) {
                        content += "\n\nANTI-LOOP: this repeated action returned the SAME observation as last time - repeating it identically produces no "
                                + "evidence. Change ONE variable (endpoint/parameter/payload/method/header), pivot rails "
                                + "(browser ↔ replay) or conclude with \"final\".";
                    } else if (nowWasted == 2) {
                        content += "\n\nANTI-LOOP (2nd useless repetition): this vector is exhausted - the NEXT identical action will be BLOCKED. "
                                + "Switch vectors now or finish with an honest \"final\".";
                    }
                    llm.add(new AiTypes.LlmMessage("tool", content, null, toolCallId));
                    lastToolContent = content;
                }
                synchronized (lock) {
                    turnToolCalls = actionsExecuted;
                }

                // Steer injects at the loop boundary - folded INTO the last tool
                // result (same alternation reason as the nudges above).
                java.util.List<SteerPending> steers = new java.util.ArrayList<>();
                synchronized (lock) {
                    if (!abort.aborted() && iteration + 1 < cfg.maxIterations()) {
                        SteerPending drain;
                        while ((drain = steerQueue.pollFirst()) != null) {
                            steers.add(drain);
                            Map<String, Object> d = new LinkedHashMap<>();
                            d.put("kind", AgentEventModel.TURN_STEER);
                            d.put("state", "steering");
                            d.put("sourceCommandId", drain.sourceCommandId());
                            storeAppend(withTurn(d, turnId, scid));
                        }
                    }
                }
                for (SteerPending sp : steers) {
                    String steerBody = sp.text();
                    if (steerBody.length() > STEER_FOLD_MAX) steerBody = steerBody.substring(0, STEER_FOLD_MAX) + " …(truncated)";
                    String steerText = "THE OPERATOR added this during the turn (take it into account from now on):\n" + steerBody;
                    if (lastToolContent != null) {
                        int last = llm.size() - 1;
                        AiTypes.LlmMessage lm = llm.get(last);
                        llm.set(last, new AiTypes.LlmMessage("tool", lm.content() + "\n\n" + steerText,
                                lm.toolCalls(), lm.toolCallId()));
                    } else {
                        llm.add(new AiTypes.LlmMessage("user", steerText));
                    }
                    Map<String, Object> steerMsg = newMessage("user", sp.text());
                    steerMsg.put("steered", true);
                    synchronized (lock) {
                        messages.add(steerMsg);
                    }
                    storeAppend(withTurn(messageAppended(steerMsg), turnId, scid));
                }
                continue;
            }

            // thought/final/action from the JSON → assistant message parts.
            Map<String, Object> parsed = wrapBareAction(AgentJsonRepair.extractJsonObject(raw));
            // Channel rescue: content arrived empty but the streamed reasoning
            // contains the protocol (GLM-5.3 sometimes emits the WHOLE answer on
            // reasoning_content with empty content and a natural end) - the
            // protocol was followed, just on the wrong channel. Extract from
            // there instead of counting a stall.
            if (parsed == null && raw.trim().isEmpty() && streamUsage != null
                    && streamUsage.reasoning() != null && !streamUsage.reasoning().trim().isEmpty()
                    && !"length".equals(streamUsage.finishReason())) {
                parsed = wrapBareAction(AgentJsonRepair.extractJsonObject(streamUsage.reasoning()));
                if (parsed != null) raw = streamUsage.reasoning();
            }
            Object thought = parsed != null ? parsed.get("thought") : null;
            Object finalText = parsed != null ? parsed.get("final") : null;
            Object action = parsed != null ? parsed.get("action") : null;
            // "final" without "thought" also ends the turn: providers sometimes
            // omit the thought - demanding both discarded a legitimate conclusion.
            boolean hasFinal = finalText instanceof String;
            boolean hasAction = action instanceof Map<?, ?> a && a.containsKey("tool");

            // Two reasoning layers persist: the provider's reasoning_content
            // (when it streamed) and the protocol's tactical thought as its OWN
            // part - it does not die when the live draft is cleared. Parse
            // failed? The live-extracted prefix becomes the part, so the context
            // is not lost.
            String thoughtStr = thought instanceof String s ? s : ctx.protoSeen[0];
            String reasoningPartId = ctx.rpid;
            String protoThoughtPartId = ctx.ptid;
            String textPartId = ctx.tpid;
            if (ctx.streamedThought.length() > 0) {
                reasoningText.append(ctx.streamedThought);
                if (!thoughtStr.isEmpty() && !thoughtStr.equals(ctx.streamedThought.toString())) {
                    protoThoughtText.append(thoughtStr);
                }
            } else if (thought instanceof String s) {
                reasoningText.append(s);
                // Without provider reasoning, the tactical-thought draft becomes
                // the persisted part (SAME partId) - live → persisted, no flicker.
                reasoningPartId = assistantId + "-proto-thought";
            } else if (!ctx.protoSeen[0].isEmpty()) {
                // Parse failed but the tactical thought started streaming: keep
                // the prefix so the operator does not lose what was read live.
                protoThoughtText.append(ctx.protoSeen[0]);
            }
            if (hasFinal) textFinalText.append((String) finalText);

            // Post-parse one-shots: ONLY complete what the live stream did not
            // cover - the reducer ACCUMULATES per partId and these are the same
            // partIds as the drafts, so republishing the whole text would
            // duplicate it on the panel.
            if (reasoningText.length() > 0 && ctx.streamedThought.length() == 0 && ctx.protoLen[0] == 0) {
                evStreamChunk(turnId, scid, AgentEventModel.CH_THOUGHT, reasoningText.toString(),
                        true, assistantId, reasoningPartId);
            }
            if (protoThoughtText.length() > ctx.protoLen[0]) {
                evStreamChunk(turnId, scid, AgentEventModel.CH_THOUGHT,
                        protoThoughtText.substring(ctx.protoLen[0]), ctx.protoLen[0] == 0,
                        assistantId, protoThoughtPartId);
            }
            if (hasFinal && ctx.protoLen[1] < textFinalText.length()) {
                evStreamChunk(turnId, scid, AgentEventModel.CH_TEXT,
                        textFinalText.substring(ctx.protoLen[1]), ctx.protoLen[1] == 0,
                        assistantId, textPartId);
            }

            // Length cut BEFORE the parse gate: finish_reason='length' with a OK
            // parse is JSON truncated mid-way (the reasoning consumed the budget)
            // - executing that half action/final is garbage; treat as a stall and
            // double the budget.
            boolean cutByLength = streamUsage != null && "length".equals(streamUsage.finishReason());
            if (cutByLength || parsed == null || (!hasFinal && !hasAction)) {
                jsonRetries++;
                // Length cut: the provider's reasoning consumes max_tokens BEFORE
                // the JSON is born - empty content, stall. Retrying with the SAME
                // ceiling fails the same way (the model thinks equally long):
                // double the budget and warn about the cut, not the protocol.
                // Empty channel: content without one byte with a natural end and
                // live reasoning - the model answered on the reasoning channel
                // (GLM-5.3 behavior). Different nudge from the protocol one.
                boolean contentEmpty = !cutByLength && raw.trim().isEmpty() && streamUsage != null
                        && streamUsage.reasoning() != null && !streamUsage.reasoning().trim().isEmpty();
                if (cutByLength) {
                    turnMaxTokens = (int) Math.min((long) turnMaxTokens * 2, AGENT_MAX_TOKENS_CAP);
                }
                // A productive turn tolerates more slips: killing a mission with
                // real actions executed over 3 malformed responses throws live
                // work away.
                int stallLimit = JSON_RETRY_LIMIT + (actionsExecuted >= 3 ? 3 : 0);
                evStatus(turnId, scid, AgentEventModel.MR_STALLED, jsonRetries, null,
                        cutByLength
                                ? "reply cut by the token ceiling - the model's reasoning consumed the budget before the JSON"
                                : contentEmpty
                                        ? "empty reply on the content channel - the model answered only in its internal reasoning"
                                        : "reply outside the JSON protocol");
                List<Map<String, Object>> parts = new ArrayList<>();
                if (reasoningText.length() > 0) parts.add(textPartMap("reasoning", reasoningPartId, reasoningText.toString()));
                if (protoThoughtText.length() > 0) parts.add(textPartMap("reasoning", protoThoughtPartId, protoThoughtText.toString()));
                Map<String, Object> assistantMsg = finishMessage(assistantId, parts, false, true,
                        System.currentTimeMillis() - startedAt, cfg.model());
                synchronized (lock) {
                    messages.add(assistantMsg);
                }
                storeAppend(withTurn(messageAppended(assistantMsg), turnId, scid));
                if (jsonRetries > stallLimit) {
                    return term(AgentEventModel.TT_FAILED, "The model did not respond in the JSON protocol after retries.");
                }
                llm.add(new AiTypes.LlmMessage("assistant", raw));
                llm.add(new AiTypes.LlmMessage("user", cutByLength
                        ? "WARNING: your reply was CUT by the token ceiling before the JSON started - the reasoning consumed the entire budget and the JSON never came. The ceiling was raised for this retry. Reply NOW with ONLY the JSON: \"thought\" in 1-2 sentences and the complete \"action\". Do NOT write long reasoning."
                        : contentEmpty
                                ? "WARNING: your reply arrived EMPTY on the content channel - you wrote everything on the internal reasoning channel. Emit the protocol JSON NOW on the content channel: {\"thought\": \"1-2 sentences\", \"action\": {\"tool\": \"...\", \"args\": {…}}}. One action per reply."
                                : "WARNING: your previous reply was cut (max_tokens) or came outside the protocol. Reply NOW with ONLY the JSON - \"thought\" in AT MOST 4 sentences and the complete \"action\". No prose before or after the JSON."));
                continue;
            }

            // Parse OK: slips count CONSECUTIVELY - reset the counter, otherwise
            // stalls spread over a long turn kill the turn at the cumulative
            // limit even with recovery between them.
            jsonRetries = 0;

            // The agent's final takes precedence over action.
            if (hasFinal) {
                List<Map<String, Object>> parts = new ArrayList<>();
                if (reasoningText.length() > 0) parts.add(textPartMap("reasoning", reasoningPartId, reasoningText.toString()));
                if (protoThoughtText.length() > 0) parts.add(textPartMap("reasoning", protoThoughtPartId, protoThoughtText.toString()));
                if (textFinalText.length() > 0) parts.add(textPartMap("text", textPartId, textFinalText.toString()));
                Map<String, Object> assistantMsg = finishMessage(assistantId, parts, false, false,
                        System.currentTimeMillis() - startedAt, cfg.model());
                synchronized (lock) {
                    messages.add(assistantMsg);
                }
                storeAppend(withTurn(messageAppended(assistantMsg), turnId, scid));
                // Conclusion with NO executed action = conversation, not mission:
                // the operator asked for ITERATION - nudge to execute before
                // accepting the final (attempt limit avoids an infinite loop of
                // early finals).
                if (actionsExecuted == 0 && earlyFinalRetries < EARLY_FINAL_LIMIT) {
                    earlyFinalRetries++;
                    evStatus(turnId, scid, AgentEventModel.MR_STALLED, earlyFinalRetries, null,
                            "final with no action - asking for execution");
                    llm.add(new AiTypes.LlmMessage("assistant", raw));
                    llm.add(new AiTypes.LlmMessage("user",
                            "OPERATOR WARNING: their request is EXECUTION (ITERATION), not a plan. You executed NO action. "
                                    + "Reply NOW with the most valuable action for the request - navigate/interact in the browser OR iterate on the "
                                    + "captured request (get_flow/replay_request), picking the right rail. If essential data is missing, "
                                    + "use ask_user. Only use \"final\" after iterating with evidence."));
                    continue;
                }
                return term(AgentEventModel.TT_SUCCESS, null);
            }

            // Action → assistant message (thought) + tool pipeline.
            actionsExecuted++;
            synchronized (lock) {
                turnToolCalls = actionsExecuted;
            }
            Map<?, ?> actionObj = (Map<?, ?>) action;
            String toolName = actionObj.get("tool") instanceof String s ? s : "";
            Map<String, Object> args = actionObj.get("args") instanceof Map<?, ?> am
                    ? castArgs(am) : new LinkedHashMap<>();

            List<Map<String, Object>> parts = new ArrayList<>();
            if (reasoningText.length() > 0) parts.add(textPartMap("reasoning", reasoningPartId, reasoningText.toString()));
            if (protoThoughtText.length() > 0) parts.add(textPartMap("reasoning", protoThoughtPartId, protoThoughtText.toString()));
            Map<String, Object> assistantMsg = finishMessage(assistantId, parts, false, false,
                    System.currentTimeMillis() - startedAt, cfg.model());
            synchronized (lock) {
                messages.add(assistantMsg);
            }
            storeAppend(withTurn(messageAppended(assistantMsg), turnId, scid));

            // ANTI-CIRCLE: repeating the SAME action (same tool + same args) is
            // only useless when it returns the SAME observation (nothing changed
            // on the target/state). 1st useless repetition = nudge; 2nd = block
            // warning; 3rd = BLOCKED - the synthetic observation forces a change
            // of variable/pivot/final.
            String signature = toolName + "|" + AgentJson.of(args);
            String prevOutput = lastOutputBySig.get(signature);
            int priorWasted = wastedBySig.getOrDefault(signature, 0);
            String observation;
            if (prevOutput != null && priorWasted >= 2) {
                observation = "ACTION BLOCKED (anti-loop): this identical action already ran 3+ times and the replies were IDENTICAL - "
                        + "there is no new information to extract from it. Change ONE variable (endpoint/parameter/payload/method/header), "
                        + "pivot rails (browser ↔ replay) or conclude with \"final\" reporting what you already proved.";
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("kind", AgentEventModel.TOOL_LIFECYCLE);
                d.put("phase", AgentEventModel.TL_FAILED);
                d.put("toolCallId", AgentEventStore.newId("tc"));
                d.put("toolName", toolName);
                d.put("error", "anti-loop: identical repetition blocked (same reply 2×)");
                storeAppend(withTurn(d, turnId, scid));
                wastedBySig.put(signature, priorWasted + 1);
            } else {
                String toolCallId = AgentEventStore.newId("tc");
                observation = executeTool(toolCallId, toolName, args, abort, turnId, scid);
                if (prevOutput != null && observation.equals(prevOutput)) {
                    wastedBySig.put(signature, priorWasted + 1);
                } else {
                    wastedBySig.put(signature, 0);
                }
            }
            lastOutputBySig.put(signature, observation);
            llm.add(new AiTypes.LlmMessage("assistant", raw));
            llm.add(new AiTypes.LlmMessage("user", "OBSERVATION (" + toolName + "):\n" + observation));
            int nowWasted = wastedBySig.getOrDefault(signature, 0);
            if (nowWasted == 1) {
                llm.add(new AiTypes.LlmMessage("user",
                        "ANTI-LOOP: this repeated action returned the SAME observation as last time - repeating it identically produces no "
                                + "evidence. Change ONE variable (endpoint/parameter/payload/method/header), pivot rails "
                                + "(browser ↔ replay) or conclude with \"final\"."));
            } else if (nowWasted == 2) {
                llm.add(new AiTypes.LlmMessage("user",
                        "ANTI-LOOP (2nd useless repetition): this vector is exhausted - the NEXT identical action will be BLOCKED. "
                                + "Switch vectors now or finish with an honest \"final\"."));
            }

            // Steer injects at the loop boundary. On the LAST frontier (no next
            // iteration) it is not consumed: the model would not see the text in
            // this turn - it falls to runTurn's fellBack and returns to the queue.
            java.util.List<SteerPending> steers = new java.util.ArrayList<>();
            synchronized (lock) {
                if (!abort.aborted() && iteration + 1 < cfg.maxIterations()) {
                    SteerPending drain;
                    while ((drain = steerQueue.pollFirst()) != null) {
                        steers.add(drain);
                        Map<String, Object> d = new LinkedHashMap<>();
                        d.put("kind", AgentEventModel.TURN_STEER);
                        d.put("state", "steering");
                        d.put("sourceCommandId", drain.sourceCommandId());
                        storeAppend(withTurn(d, turnId, scid));
                    }
                }
            }
            for (SteerPending sp : steers) {
                String steerBody = sp.text();
                if (steerBody.length() > STEER_FOLD_MAX) steerBody = steerBody.substring(0, STEER_FOLD_MAX) + " …(truncated)";
                llm.add(new AiTypes.LlmMessage("user",
                        "THE OPERATOR added this during the turn (take it into account from now on):\n" + steerBody));
                Map<String, Object> steerMsg = newMessage("user", sp.text());
                steerMsg.put("steered", true);
                synchronized (lock) {
                    messages.add(steerMsg);
                }
                storeAppend(withTurn(messageAppended(steerMsg), turnId, scid));
            }
        }

        return term(AgentEventModel.TT_FAILED, "Limit of " + cfg.maxIterations() + " iterations reached.");
    }

    /** Drains the steer queue into the conversation as operator messages and
     *  steering events; used right after a steer-cut model call, where there is
     *  no tool result yet to fold the interjections into. */
    private void drainSteerInto(List<AiTypes.LlmMessage> llm, String turnId, String scid) {
        java.util.List<SteerPending> steers = new java.util.ArrayList<>();
        synchronized (lock) {
            SteerPending drain;
            while ((drain = steerQueue.pollFirst()) != null) {
                steers.add(drain);
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("kind", AgentEventModel.TURN_STEER);
                d.put("state", "steering");
                d.put("sourceCommandId", drain.sourceCommandId());
                storeAppend(withTurn(d, turnId, scid));
            }
        }
        for (SteerPending sp : steers) {
            String steerBody = sp.text();
            if (steerBody.length() > STEER_FOLD_MAX) steerBody = steerBody.substring(0, STEER_FOLD_MAX) + " …(truncated)";
            Map<String, Object> steerMsg = newMessage("user", sp.text());
            steerMsg.put("steered", true);
            synchronized (lock) {
                messages.add(steerMsg);
            }
            storeAppend(withTurn(messageAppended(steerMsg), turnId, scid));
            llm.add(new AiTypes.LlmMessage("user",
                    "THE OPERATOR added this during the turn (take it into account from now on):\n" + steerBody));
        }
    }

    /** Streamed chunk handler of the agent turn (attempt-scoped accumulators). */
    private void onAgentChunk(TurnAbort abort, String turnId, String scid, String assistantId,
                              AttemptCtx ctx, AiTypes.StreamChunk chunk) {
        if (abort.aborted()) return;
        // Provider reasoning_content (GLM/DeepSeek) streams straight to the
        // current iteration's panel - the protocol's JSON thought is still
        // published (extracted incrementally), on its own partId.
        if (AgentEventModel.CH_THOUGHT.equals(chunk.channel())) {
            if (!ctx.sawStreaming) ctx.sawStreaming = true;
            evStreamChunk(turnId, scid, AgentEventModel.CH_THOUGHT, chunk.delta(),
                    ctx.streamedThought.length() == 0, assistantId, ctx.rpid);
            ctx.streamedThought.append(chunk.delta());
        }
        if (AgentEventModel.CH_TEXT.equals(chunk.channel())) {
            // Content = protocol JSON - extract thought/final LIVE (incremental
            // decode, only the delta that is new).
            ctx.rawAcc.append(chunk.delta());
            String t = AgentJsonRepair.extractJsonStringField(ctx.rawAcc.toString(), "thought");
            if (t.length() > ctx.protoLen[0]) {
                evStreamChunk(turnId, scid, AgentEventModel.CH_THOUGHT, t.substring(ctx.protoLen[0]),
                        ctx.protoLen[0] == 0, assistantId, assistantId + "-proto-thought");
                ctx.protoLen[0] = t.length();
                ctx.protoSeen[0] = t;
            }
            String fin = AgentJsonRepair.extractJsonStringField(ctx.rawAcc.toString(), "final");
            if (fin.length() > ctx.protoLen[1]) {
                evStreamChunk(turnId, scid, AgentEventModel.CH_TEXT, fin.substring(ctx.protoLen[1]),
                        ctx.protoLen[1] == 0, assistantId, assistantId + "-proto-final");
                ctx.protoLen[1] = fin.length();
            }
        }
    }

    // ── tool execution (delegated to the pipeline) ────────────────────────────

    /**
     * One tool call through {@link AgentPipeline#execute}: the pipeline owns
     * scheduled/started events, permission auto-allow, validation, timeout,
     * elicitation 2-pass and result budget; this session supplies the Env
     * (emitter = event store append, gates that block on the operator, mode,
     * allowAlways, catalog, allowlist, abort, host context).
     */
    private String executeTool(String toolCallId, String toolName, Map<String, Object> args,
                               TurnAbort abort, String turnId, String scid) {
        AgentPipeline.Env env = new AgentPipeline.Env() {
            @Override public String sessionId() { return id; }

            @Override
            public AgentPipeline.Emitter emitter() {
                return (kind, data) -> {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("kind", kind);
                    if (data != null) d.putAll(data);
                    storeAppend(withTurn(d, turnId, scid));
                };
            }

            @Override
            public AgentPipeline.PermissionGate permissionGate() {
                // qualified: inside the Env the unqualified name would hit the
                // interface's own no-arg permissionGate()
                return AgentSessionManager.this.permissionGate(abort, turnId, scid);
            }

            @Override
            public AgentPipeline.ElicitationGate elicitationGate() {
                return AgentSessionManager.this.elicitationGate(abort, turnId, scid);
            }

            @Override public SessionMode mode() { return config.mode(); }

            @Override public Set<String> allowAlways() { return allowAlways; }

            @Override public Map<String, AgentPipeline.RegisteredTool> catalog() { return catalog; }

            @Override public List<String> allowlist() { return config.tools(); }

            @Override public AgentPipeline.AiApiAbort abort() { return abort; }

            @Override
            public AgentToolModel.HostContext hostContext() {
                return new AgentToolModel.HostContext(id, hosts, support, abort);
            }
        };
        try {
            String observation = AgentPipeline.execute(toolCallId, toolName, args, env);
            return observation == null ? "" : observation;
        } catch (RuntimeException err) {
            // The pipeline never throws by contract; belt and suspenders so a
            // broken tool cannot kill the turn loop.
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("kind", AgentEventModel.TOOL_LIFECYCLE);
            d.put("phase", AgentEventModel.TL_FAILED);
            d.put("toolCallId", toolCallId);
            d.put("toolName", toolName);
            d.put("error", err.getMessage() != null ? err.getMessage() : String.valueOf(err));
            storeAppend(withTurn(d, turnId, scid));
            return "Error in '" + toolName + "': " + (err.getMessage() != null ? err.getMessage() : String.valueOf(err));
        }
    }

    /**
     * Permission gate: emits permission.lifecycle requested, blocks on a latch
     * until respond() resolves, then emits resolved (allow) or denied (deny).
     * The auto-allow audit ("resolved allow" without a card) is the pipeline's
     * job - this gate only runs when a card is actually needed.
     */
    private AgentPipeline.PermissionGate permissionGate(TurnAbort abort, String turnId, String scid) {
        return new AgentPipeline.PermissionGate() {
            @Override
            public Decision request(String requestId, String toolName, String approvalReason, String riskLevel) {
                String reason = approvalReason == null || approvalReason.isEmpty()
                        ? "This tool requires operator approval." : approvalReason;
                Map<String, Object> req = new LinkedHashMap<>();
                req.put("kind", AgentEventModel.PERMISSION_LIFECYCLE);
                req.put("phase", AgentEventModel.PL_REQUESTED);
                req.put("requestId", requestId);
                req.put("toolName", toolName);
                req.put("riskLevel", riskLevel == null || riskLevel.isEmpty() ? "medium" : riskLevel);
                req.put("reason", reason);
                storeAppend(withTurn(req, turnId, scid));

                RespondInput decision = waitForInteraction(requestId, abort);
                if (decision == null || !"accept".equals(decision.action())) {
                    String denialReason = decision != null && decision.reason() != null
                            ? decision.reason() : "denied by the operator";
                    Map<String, Object> den = new LinkedHashMap<>();
                    den.put("kind", AgentEventModel.PERMISSION_LIFECYCLE);
                    den.put("phase", AgentEventModel.PL_DENIED);
                    den.put("requestId", requestId);
                    den.put("toolName", toolName);
                    den.put("riskLevel", riskLevel == null || riskLevel.isEmpty() ? "medium" : riskLevel);
                    den.put("reason", denialReason);
                    den.put("decision", "deny");
                    storeAppend(withTurn(den, turnId, scid));
                    return new Decision(false, false);
                }
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("kind", AgentEventModel.PERMISSION_LIFECYCLE);
                res.put("phase", AgentEventModel.PL_RESOLVED);
                res.put("requestId", requestId);
                res.put("toolName", toolName);
                res.put("riskLevel", riskLevel == null || riskLevel.isEmpty() ? "medium" : riskLevel);
                res.put("reason", approvalReason == null ? "" : approvalReason);
                res.put("decision", "allow");
                storeAppend(withTurn(res, turnId, scid));
                return new Decision(true, decision.alwaysAllow());
            }
        };
    }

    /**
     * Elicitation gate: emits elicitation.request, blocks until the operator
     * answers, emits elicitation.resolved (accept with answers / deny / cancel).
     */
    private AgentPipeline.ElicitationGate elicitationGate(TurnAbort abort, String turnId, String scid) {
        return new AgentPipeline.ElicitationGate() {
            @Override
            public Map<String, String> ask(String requestId, List<Map<String, Object>> questions) {
                // The request itself was already emitted by the tool registry
                // (with the toolCallId); this gate owns the resolution only -
                // emitting both made every elicitation persist twice.
                RespondInput decision = waitForInteraction(requestId, abort);
                if (decision == null || !"accept".equals(decision.action())) {
                    Map<String, Object> res = new LinkedHashMap<>();
                    res.put("kind", AgentEventModel.ELICITATION_RESOLVED);
                    res.put("requestId", requestId);
                    res.put("action", decision != null && "deny".equals(decision.action()) ? "deny" : "cancel");
                    if (decision != null && decision.reason() != null) res.put("denialReason", decision.reason());
                    storeAppend(withTurn(res, turnId, scid));
                    return null;
                }
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("kind", AgentEventModel.ELICITATION_RESOLVED);
                res.put("requestId", requestId);
                res.put("action", "accept");
                res.put("answers", decision.answers() == null ? Map.of() : decision.answers());
                storeAppend(withTurn(res, turnId, scid));
                return decision.answers() == null ? new LinkedHashMap<>() : decision.answers();
            }
        };
    }

    /**
     * Waits for the operator's response (respond()) or the abort. Polls the
     * latch so a pipeline timeout/abort cannot leave a gate thread blocked
     * forever on a stream the network stack does not cancel.
     */
    private RespondInput waitForInteraction(String requestId, TurnAbort abort) {
        PendingInteraction p = new PendingInteraction();
        synchronized (lock) {
            if (destroyed) return null;
            pending.put(requestId, p);
        }
        try {
            while (true) {
                if (p.latch.await(200, TimeUnit.MILLISECONDS)) return p.result;
                if (abort != null && abort.aborted()) {
                    synchronized (lock) {
                        pending.remove(requestId);
                    }
                    return null;
                }
                synchronized (lock) {
                    if (destroyed) {
                        pending.remove(requestId);
                        return null;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            synchronized (lock) {
                pending.remove(requestId);
            }
            return null;
        }
    }

    // ── hydration ─────────────────────────────────────────────────────────────

    /**
     * Reopens a persisted mission: puts the events back in the store (dedupe by
     * eventId preserves seq/occurredAt) and rebuilds the transcript from the
     * message.appended. Nothing is re-executed - events are facts.
     */
    public void hydrate(AgentSessionConfig cfg, List<Map<String, Object>> events) {
        synchronized (lock) {
            config = cfg;
            createdAt = System.currentTimeMillis();
            updatedAt = createdAt;
        }
        for (Map<String, Object> e : events) {
            store.append(e, id);
        }
        // Seq floor: the ephemerals (stream.chunk) consumed seq without hitting
        // disk - the persisted eventIds sit above the local count. Without this
        // floor, the next local append generates an id that already exists in
        // the JSONL → dedupe drops it, the seq does not advance and the session
        // freezes (events never leave again: the chat "limbo"). New ids are born
        // above the whole history.
        long maxSeq = -1;
        for (Map<String, Object> e : events) {
            if (e.get("seq") instanceof Number n) maxSeq = Math.max(maxSeq, n.longValue());
        }
        if (maxSeq >= 0) store.ensureSeqFloor(id, maxSeq);

        // One pass only: messages + last queue + pending steer from the replay -
        // the app can die with items in the queue or a submitted steer; without
        // this, the operator's text vanishes from the rehydrated state (limbo
        // after a restart).
        List<Map<String, Object>> lastQueue = null;
        java.util.List<Map<String, Object>> rebuiltSteers = new java.util.ArrayList<>();
        for (AgentEventModel.SessionEvent e : store.replay(id)) {
            // A11: the meter rebuilds from the facts so a reopen does not zero it
            if (AgentEventModel.USAGE_DELTA.equals(e.kind())) {
                if (e.data().get("inputTokens") instanceof Number n) sessionInputTokens += n.longValue();
                if (e.data().get("outputTokens") instanceof Number n) sessionOutputTokens += n.longValue();
            }
            if (AgentEventModel.MESSAGE_APPENDED.equals(e.kind())) {
                Object msg = e.data().get("message");
                if (msg instanceof Map<?, ?> m && m.get("id") instanceof String) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> mm = (Map<String, Object>) m;
                    synchronized (lock) {
                        messages.add(mm);
                    }
                }
            } else if (AgentEventModel.QUEUE_UPDATED.equals(e.kind())) {
                if (e.data().get("queue") instanceof List<?> l) {
                    List<Map<String, Object>> q = new ArrayList<>();
                    for (Object o : l) {
                        if (o instanceof Map<?, ?> m) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> mm = (Map<String, Object>) m;
                            q.add(mm);
                        }
                    }
                    lastQueue = q;
                }
            } else if (AgentEventModel.TURN_STEER.equals(e.kind())) {
                // Replay the steer queue: submitting enqueues, steering/guided
                // (consumed at a boundary) and fellBack (re-queued as a turn)
                // remove the oldest waiting one.
                if ("submitting".equals(e.str("state"))
                        && e.data().get("text") instanceof String
                        && e.data().get("sourceCommandId") instanceof String) {
                    rebuiltSteers.add(e.data());
                } else if ("steering".equals(e.str("state")) && !rebuiltSteers.isEmpty()) {
                    rebuiltSteers.remove(0);
                }
                // guided is redundant with steering; fellBack re-queues through
                // the queue snapshot, which already rebuilt the turn items.
            }
        }
        synchronized (lock) {
            if (lastQueue != null) {
                for (Map<String, Object> q : lastQueue) {
                    String qid = q.get("queueItemId") instanceof String s && !s.isEmpty() ? s : AgentEventStore.newId("q");
                    String text = q.get("text") instanceof String s ? s : "";
                    queue.add(new QueueItem(qid, AgentEventStore.newId("cmd"), text, false));
                }
            }
            for (Map<String, Object> rs : rebuiltSteers) {
                steerQueue.add(new SteerPending((String) rs.get("text"),
                        (String) rs.get("sourceCommandId"), AgentEventStore.newId("q")));
            }
            if (!events.isEmpty()) {
                createdAt = events.get(0).get("occurredAt") instanceof Number n ? n.longValue() : createdAt;
                updatedAt = events.get(events.size() - 1).get("occurredAt") instanceof Number n
                        ? n.longValue() : updatedAt;
            }
        }
        repairOpenWork();
    }

    /**
     * Hydration repair: the app can die in the middle of a turn, a permission
     * approval or an elicitation - the facts stay open on disk and the mission
     * reopens with a ghost turn ("running" forever) or a zombie permission card.
     * Events are facts and are not rewritten: we derive the missing closures and
     * append them to the store (in memory), so the rehydrated state is born
     * coherent.
     */
    private void repairOpenWork() {
        Map<String, AgentEventModel.SessionEvent> openPerms = new LinkedHashMap<>();
        Map<String, AgentEventModel.SessionEvent> openElits = new LinkedHashMap<>();
        boolean openTurn = false;
        for (AgentEventModel.SessionEvent e : store.replay(id)) {
            switch (e.kind()) {
                case AgentEventModel.TURN_STARTED -> openTurn = true;
                case AgentEventModel.TURN_TERMINAL -> openTurn = false;
                case AgentEventModel.PERMISSION_LIFECYCLE -> {
                    if (AgentEventModel.PL_REQUESTED.equals(e.str("phase"))) openPerms.put(e.str("requestId"), e);
                    else openPerms.remove(e.str("requestId"));
                }
                case AgentEventModel.ELICITATION_REQUEST -> openElits.put(e.str("requestId"), e);
                case AgentEventModel.ELICITATION_RESOLVED -> openElits.remove(e.str("requestId"));
                default -> { /* other kinds are not open work */ }
            }
        }
        if (openTurn) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("kind", AgentEventModel.TURN_TERMINAL);
            d.put("status", AgentEventModel.TT_INTERRUPTED);
            d.put("error", "App restarted - turn interrupted.");
            store.append(d, id);
        }
        for (AgentEventModel.SessionEvent p : openPerms.values()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("kind", AgentEventModel.PERMISSION_LIFECYCLE);
            d.put("phase", AgentEventModel.PL_DENIED);
            d.put("requestId", p.str("requestId"));
            d.put("toolName", p.str("toolName"));
            d.put("riskLevel", p.str("riskLevel"));
            if (p.str("sideEffectScope") != null) d.put("sideEffectScope", p.str("sideEffectScope"));
            if (p.str("reason") != null) d.put("reason", p.str("reason"));
            d.put("decision", "deny");
            store.append(d, id);
        }
        for (AgentEventModel.SessionEvent e : openElits.values()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("kind", AgentEventModel.ELICITATION_RESOLVED);
            d.put("requestId", e.str("requestId"));
            d.put("action", "cancel");
            d.put("denialReason", "Session restarted - request expired.");
            store.append(d, id);
        }
    }

    // ── context compaction + message normalization ────────────────────────────

    /**
     * Context window: the agent history grows without a ceiling (each iteration
     * adds the raw JSON + the tool observation) - with a giant context the
     * prefill gets slow and the whole request blows the provider timeout.
     * Keeps: system + first message (goal) + last N verbatim; the middle is
     * truncated per message and, if still above the ceiling, the middle is
     * dropped entirely.
     */
    static List<AiTypes.LlmMessage> compactForContext(List<AiTypes.LlmMessage> msgs) {
        int size = 0;
        for (AiTypes.LlmMessage m : msgs) size += m.content().length();
        if (size <= CONTEXT_MAX_CHARS) return msgs;
        List<AiTypes.LlmMessage> system = new ArrayList<>();
        List<AiTypes.LlmMessage> rest = new ArrayList<>();
        for (AiTypes.LlmMessage m : msgs) {
            if ("system".equals(m.role())) system.add(m);
            else rest.add(m);
        }
        if (rest.size() <= CONTEXT_TAIL + 1) {
            // Only the current turn - truncate the individual observations. The
            // operator's goal (rest[0]) has a high ceiling and the LAST message
            // (current iteration) stays INTACT: losing the mission prompt or the
            // current observation kills the iteration with silenced context.
            List<AiTypes.LlmMessage> out = new ArrayList<>(system);
            for (int i = 0; i < rest.size(); i++) {
                AiTypes.LlmMessage m = rest.get(i);
                if (i == 0 && m.content().length() > 16_000) {
                    out.add(new AiTypes.LlmMessage(m.role(), m.content().substring(0, 16_000) + " …[truncated]",
                            m.toolCalls(), m.toolCallId()));
                } else if (i == rest.size() - 1) {
                    out.add(m);
                } else if (m.content().length() > 4_000) {
                    out.add(new AiTypes.LlmMessage(m.role(), m.content().substring(0, 4_000) + " …[truncated]",
                            m.toolCalls(), m.toolCallId()));
                } else {
                    out.add(m);
                }
            }
            return out;
        }
        List<AiTypes.LlmMessage> head = new ArrayList<>(rest.subList(0, 1));
        // The tail is never dropped, but it is also never allowed to blow the
        // prefill up: recent tool observations (browser snapshots) run to tens
        // of kilobytes each, and twelve of them unsized made the provider slow
        // no matter how the middle was compacted.
        List<AiTypes.LlmMessage> tail = new ArrayList<>();
        for (AiTypes.LlmMessage m : rest.subList(rest.size() - CONTEXT_TAIL, rest.size())) {
            tail.add(m.content().length() > 4_000
                    ? new AiTypes.LlmMessage(m.role(), m.content().substring(0, 4_000) + " …[truncated]",
                            m.toolCalls(), m.toolCallId())
                    : m);
        }
        List<AiTypes.LlmMessage> middle = new ArrayList<>(rest.subList(1, rest.size() - CONTEXT_TAIL));
        List<AiTypes.LlmMessage> compacted = new ArrayList<>(system);
        compacted.addAll(head);
        compacted.add(new AiTypes.LlmMessage("user",
                "[… " + middle.size() + " earlier messages of this turn compacted to fit the context …]"));
        for (AiTypes.LlmMessage m : middle) {
            compacted.add(m.content().length() > 800
                    ? new AiTypes.LlmMessage(m.role(), m.content().substring(0, 800) + " …[truncated]",
                            m.toolCalls(), m.toolCallId()) : m);
        }
        compacted.addAll(tail);
        int compactedSize = 0;
        for (AiTypes.LlmMessage m : compacted) compactedSize += m.content().length();
        if (compactedSize > CONTEXT_MAX_CHARS) {
            compacted = new ArrayList<>(system);
            compacted.addAll(head);
            compacted.addAll(tail);
        }
        return compacted;
    }

    /**
     * Normalizes the history for the request: Anthropic demands alternating
     * roles and non-empty content - consecutive users (observation + steer) and
     * assistants with empty content (stall of an empty response) turned into
     * NON-retryable HTTP 400s and killed the turn. Merges consecutive users and
     * skips empty assistants - EXCEPT ones carrying FA5 native tool calls (the
     * tool_use linkage would break and the tool results would orphan).
     *
     * <p>Tool results must pair with a native assistant tool_call and carry a
     * non-empty tool_call_id - strict providers (OpenRouter among them) answer
     * HTTP 400 to anything else. One that lost its pair to compaction, or its
     * id to an older save, is refolded as plain user text: the content stays,
     * the protocol stays whole.
     */
    static List<AiTypes.LlmMessage> normalizeLlmMessages(List<AiTypes.LlmMessage> msgs) {
        List<AiTypes.LlmMessage> out = new ArrayList<>();
        java.util.Set<String> pendingCallIds = new java.util.HashSet<>();
        for (AiTypes.LlmMessage m : msgs) {
            if ("assistant".equals(m.role()) && m.hasToolCalls()) {
                for (AiTypes.ToolCall tc : m.toolCalls()) pendingCallIds.add(tc.id());
            }
            if ("tool".equals(m.role())) {
                boolean paired = m.toolCallId() != null && !m.toolCallId().trim().isEmpty()
                        && pendingCallIds.remove(m.toolCallId().trim());
                if (!paired) m = new AiTypes.LlmMessage("user", m.content());
            }
            if ("assistant".equals(m.role()) && m.content().trim().isEmpty() && !m.hasToolCalls()) continue;
            AiTypes.LlmMessage prev = out.isEmpty() ? null : out.get(out.size() - 1);
            if ("user".equals(m.role()) && prev != null && "user".equals(prev.role())) {
                out.set(out.size() - 1, new AiTypes.LlmMessage("user", prev.content() + "\n\n" + m.content()));
            } else {
                out.add(m);
            }
        }
        return out;
    }

    // ── events / messages / utils ─────────────────────────────────────────────

    /**
     * Appends one fact to the store and distributes it to this session's UI
     * listeners. Zombie guard: after destroy, the aborted runtime can still try
     * to emit (a tool pipe in flight) - ghost events would land AFTER the
     * terminal in the JSONL.
     */
    private AgentEventModel.SessionEvent storeAppend(Map<String, Object> draft) {
        if (destroyed) return null;
        AgentEventModel.SessionEvent e = store.append(draft, id);
        if (e != null) {
            for (Consumer<AgentEventModel.SessionEvent> l : uiListeners) {
                try {
                    l.accept(e);
                } catch (RuntimeException err) {
                    // a broken listener cannot take down the producer
                    barfsuite.core.Debug.error("[agent/session] listener failed", err);
                }
            }
        }
        return e;
    }

    /** Envelope the draft with the turn; the draft wins over the envelope keys. */
    private static Map<String, Object> withTurn(Map<String, Object> draft, String turnId, String sourceCommandId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("turnId", turnId);
        m.put("sourceCommandId", sourceCommandId);
        m.putAll(draft);
        return m;
    }

    private void evStreamChunk(String turnId, String scid, String channel, String delta,
                               boolean firstChunk, String assistantMessageId, String partId) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", AgentEventModel.STREAM_CHUNK);
        d.put("channel", channel);
        d.put("delta", delta);
        d.put("firstChunk", firstChunk);
        d.put("assistantMessageId", assistantMessageId);
        d.put("partId", partId);
        storeAppend(withTurn(d, turnId, scid));
    }

    private void evStatus(String turnId, String scid, String status, Integer attempt,
                          Integer retryDelayMs, String error) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", AgentEventModel.MODEL_REQUEST_STATUS);
        d.put("status", status);
        if (attempt != null) d.put("attempt", attempt);
        if (retryDelayMs != null) d.put("retryDelayMs", retryDelayMs);
        if (error != null) d.put("error", error);
        storeAppend(withTurn(d, turnId, scid));
    }

    /**
     * One request's usage fact. A11: the event carries {@code contextTokens}
     * (the chars/4 estimate of the exact payload sent) so the panel's meter
     * keeps a context-in-use figure even when the provider sends no counts;
     * the session totals accumulate for the snapshot.
     */
    private void evUsage(String turnId, String scid, AiTypes.StreamResult u, long contextTokens) {
        if (u == null) return;
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", AgentEventModel.USAGE_DELTA);
        if (contextTokens > 0) d.put("contextTokens", contextTokens);
        if (u.inputTokens() != null) {
            d.put("inputTokens", u.inputTokens());
            turnInputTokens += u.inputTokens();
            sessionInputTokens += u.inputTokens();
        }
        if (u.outputTokens() != null) {
            d.put("outputTokens", u.outputTokens());
            turnOutputTokens += u.outputTokens();
            sessionOutputTokens += u.outputTokens();
        }
        storeAppend(withTurn(d, turnId, scid));
    }

    private static Map<String, Object> messageAppended(Map<String, Object> message) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", AgentEventModel.MESSAGE_APPENDED);
        d.put("message", message);
        return d;
    }

    private static Map<String, Object> textPartMap(String type, String partId, String text) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", type);
        p.put("partId", partId);
        p.put("text", text);
        return p;
    }

    private static Map<String, Object> newMessage(String role, String text) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", AgentEventStore.newId("msg"));
        m.put("role", role);
        m.put("content", text);
        m.put("timestamp", System.currentTimeMillis());
        List<Object> parts = new ArrayList<>();
        parts.add(textPartMap("text", AgentEventStore.newId("part"), text));
        m.put("parts", parts);
        return m;
    }

    private static Map<String, Object> finishMessage(String id, List<Map<String, Object>> parts,
                                                     boolean interrupted, boolean error,
                                                     long durationMs, String model) {
        StringBuilder content = new StringBuilder();
        for (Map<String, Object> p : parts) {
            if ("text".equals(p.get("type"))) content.append(p.get("text"));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("role", "assistant");
        m.put("content", content.toString());
        m.put("timestamp", System.currentTimeMillis());
        if (model != null) m.put("model", model);
        m.put("durationMs", durationMs);
        if (interrupted) m.put("interrupted", true);
        if (error) m.put("error", true);
        m.put("parts", parts);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castArgs(Map<?, ?> raw) {
        return (Map<String, Object>) raw;
    }

    /**
     * FA5: the native call's arguments JSON into an args Map - the same repair
     * as the protocol JSON (a fragment stream can end truncated); absent or
     * unparseable → empty map, so the pipeline's own validation answers with a
     * fixable error observation instead of the turn dying.
     */
    private static Map<String, Object> parseNativeArgs(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) return new LinkedHashMap<>();
        Map<String, Object> m = AgentJsonRepair.extractJsonObject(argumentsJson);
        return m != null ? m : new LinkedHashMap<>();
    }

    /** Aborts-aware delay (resolves early when the turn is stopped). */
    private static void delay(long ms, TurnAbort abort) {
        long deadline = System.currentTimeMillis() + ms;
        while (!abort.aborted()) {
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) return;
            try {
                Thread.sleep(Math.min(remain, 100));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** UI state snapshot: liveStatus, pendingInteractions, queue, lastUsage. */
    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Map<String, Object>> msgs;
        List<Map<String, Object>> q = new ArrayList<>();
        synchronized (lock) {
            msgs = new ArrayList<>(messages);
            for (QueueItem qi : queue) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("queueItemId", qi.queueItemId);
                e.put("text", qi.text);
                q.add(e);
            }
        }
        m.put("id", id);
        m.put("title", config.title());
        m.put("messages", msgs);
        m.put("queue", q);
        TurnHandle at = activeTurn;
        m.put("activeTurnId", at == null ? null : at.turnId());
        m.put("busy", at != null);
        synchronized (lock) {
            SteerPending sp = steerQueue.peekFirst();
            if (sp == null) {
                m.put("steerPending", null);
            } else {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("text", sp.text());
                s.put("sourceCommandId", sp.sourceCommandId());
                m.put("steerPending", s);
            }
            m.put("steerCount", steerQueue.size());
        }
        m.put("liveStatus", liveStatusOf());
        m.put("pendingInteractions", pending.size());
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("inputTokens", lastInputTokens);
        usage.put("outputTokens", lastOutputTokens);
        m.put("lastUsage", usage);
        // A11 meter: session-cumulative in/out tokens (provider counts when sent)
        Map<String, Object> sessionUsage = new LinkedHashMap<>();
        sessionUsage.put("inputTokens", sessionInputTokens);
        sessionUsage.put("outputTokens", sessionOutputTokens);
        m.put("sessionUsage", sessionUsage);
        return m;
    }

    private String liveStatusOf() {
        if (!pending.isEmpty()) return "waiting";
        if (activeTurn != null) return "running";
        List<AgentEventModel.SessionEvent> evs = store.replay(id);
        for (int i = evs.size() - 1; i >= 0; i--) {
            AgentEventModel.SessionEvent e = evs.get(i);
            if (AgentEventModel.TURN_TERMINAL.equals(e.kind())) {
                return AgentEventModel.TT_FAILED.equals(e.str("status")) ? "error" : "completed";
            }
        }
        return "idle";
    }
}
