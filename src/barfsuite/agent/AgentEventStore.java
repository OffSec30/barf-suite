package barfsuite.agent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * EventStore: the agent's append-only event store. Guarantees:
 *
 * - <b>Dedupe with a FIFO window</b>: repeated eventIds are dropped; the window
 *   remembers the last {@link #WINDOW} ids - network
 *   redeliveries and replays never duplicate events.
 * - <b>Per-session normalized seq</b>: the store assigns a monotonic per-session
 *   {@code seq}; consumers trust the order without trusting the producer.
 * - <b>Subscription + full replay</b>: listeners receive live events; a replay
 *   returns the session's complete history in order.
 *
 * The schema validation was replaced by manual checks (data values must be
 * String/Number/Boolean/Map/List; per-kind required fields), same rejections.
 */
public final class AgentEventStore {
    /** Dedupe window size. */
    public static final int WINDOW = 10_000;

    /** Envelope keys are consumed by the store; everything else is event data. */
    private static final Set<String> ENVELOPE_KEYS = Set.of("eventId", "seq", "occurredAt", "sessionId", "kind");

    private static final Set<String> KINDS = Set.of(
            AgentEventModel.TURN_STARTED, AgentEventModel.MODEL_REQUEST_STATUS, AgentEventModel.STREAM_CHUNK,
            AgentEventModel.TOOL_LIFECYCLE, AgentEventModel.PERMISSION_LIFECYCLE, AgentEventModel.ELICITATION_REQUEST,
            AgentEventModel.ELICITATION_RESOLVED, AgentEventModel.USAGE_DELTA, AgentEventModel.MESSAGE_APPENDED,
            AgentEventModel.TURN_TERMINAL, AgentEventModel.TURN_STEER, AgentEventModel.QUEUE_UPDATED);

    private final Object lock = new Object();
    private final Map<String, List<AgentEventModel.SessionEvent>> bySession = new LinkedHashMap<>();
    private final Map<String, Set<String>> seen = new LinkedHashMap<>();
    private final Map<String, Deque<String>> seenFifo = new LinkedHashMap<>();
    private final Map<String, Long> seqBySession = new LinkedHashMap<>();
    private final CopyOnWriteArrayList<Consumer<AgentEventModel.SessionEvent>> listeners = new CopyOnWriteArrayList<>();

    private static final AtomicLong ID_COUNTER = new AtomicLong();

    /** Short unique id (not cryptographic - internal addressing only). */
    public static String newId(String prefix) {
        long n = ID_COUNTER.incrementAndGet() % Long.MAX_VALUE;
        String rnd = Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), 36);
        return prefix + "_" + Long.toString(System.currentTimeMillis(), 36) + "_" + Long.toString(n, 36)
                + rnd.substring(0, Math.min(4, rnd.length()));
    }

    /**
     * Registers and distributes one event. Returns the complete event, or null
     * when it was a duplicate inside the window or failed validation. The draft
     * is a flat map: {@code kind} + kind-specific data fields (+ optional
     * eventId/occurredAt - an explicit eventId marks a replayed/hydrated fact,
     * a generated one is always a NEW append). The per-session {@code seq} is
     * assigned here and always wins over the draft's.
     */
    public AgentEventModel.SessionEvent append(Map<String, Object> draft, String sessionId) {
        if (sessionId == null || sessionId.isEmpty() || draft == null) return null;
        AgentEventModel.SessionEvent event;
        List<Consumer<AgentEventModel.SessionEvent>> snapshot;
        synchronized (lock) {
            long seq = (seqBySession.getOrDefault(sessionId, -1L)) + 1;
            String explicit = draft.get("eventId") instanceof String s && !s.isEmpty() ? s : null;
            String eventId = explicit != null ? explicit : sessionId + ":" + seq;
            // Locally generated id: an append is NEVER a redelivery. If the id
            // collided with history (old hydrates left ephemeral ids in seq that
            // never hit disk - the JSONL keeps sparse seqs above the local count),
            // advance the seq and regenerate instead of trapping the session in a
            // collision that never leaves (markSeen false does not advance seq).
            // Resolved BEFORE building the event - the valid event can never carry
            // an already-superseded id.
            if (explicit == null) {
                int guard = 0;
                while (hasSeen(sessionId, eventId)) {
                    // seqBySession still holds the PREVIOUS append's seq (this one
                    // did not validate) - advance from the map directly, never
                    // from the stale local value.
                    seq = Math.max(seq, seqBySession.getOrDefault(sessionId, 0L)) + 1;
                    eventId = sessionId + ":" + seq;
                    if (++guard > WINDOW) return null; // defensive give-up (should not happen)
                }
            }
            long occurredAt = draft.get("occurredAt") instanceof Number n && n.longValue() >= 0
                    ? n.longValue() : System.currentTimeMillis();
            String kind = draft.get("kind") instanceof String k ? k : null;
            Map<String, Object> data = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : draft.entrySet()) {
                if (!ENVELOPE_KEYS.contains(e.getKey()) && e.getValue() != null) data.put(e.getKey(), e.getValue());
            }
            if (!KINDS.contains(kind) || eventId.isEmpty() || seq < 0 || occurredAt < 0
                    || !validData(kind, data)) {
                // An invalid event neither enters the store nor is distributed.
                barfsuite.core.Debug.error("[agent/store] invalid event dropped: kind=" + kind, null);
                return null;
            }
            if (!markSeen(sessionId, eventId)) {
                return null; // redelivery of the same fact inside the window (explicit id)
            }
            seqBySession.put(sessionId, seq);
            List<AgentEventModel.SessionEvent> list = bySession.get(sessionId);
            if (list == null) {
                list = new ArrayList<>();
                bySession.put(sessionId, list);
            }
            event = new AgentEventModel.SessionEvent(sessionId, eventId, seq, occurredAt, kind, data);
            list.add(event);
            snapshot = new ArrayList<>(listeners);
        }
        for (Consumer<AgentEventModel.SessionEvent> l : snapshot) {
            try {
                l.accept(event);
            } catch (RuntimeException err) {
                // A broken listener cannot take down the producer.
                barfsuite.core.Debug.error("[agent/store] listener failed", err);
            }
        }
        return event;
    }

    /** Side-effect free query: is the eventId already in the session's window? */
    private boolean hasSeen(String sessionId, String eventId) {
        Set<String> set = seen.get(sessionId);
        return set != null && set.contains(eventId);
    }

    /** Marks eventId as seen; false when it was already in the window. */
    private boolean markSeen(String sessionId, String eventId) {
        Set<String> set = seen.get(sessionId);
        Deque<String> fifo = seenFifo.get(sessionId);
        if (set == null || fifo == null) {
            set = new HashSet<>();
            fifo = new ArrayDeque<>();
            seen.put(sessionId, set);
            seenFifo.put(sessionId, fifo);
        }
        if (!set.add(eventId)) return false;
        fifo.addLast(eventId);
        while (fifo.size() > WINDOW) {
            String evicted = fifo.pollFirst();
            if (evicted != null) set.remove(evicted);
        }
        return true;
    }

    /** Complete history of one session in seq order. */
    public List<AgentEventModel.SessionEvent> replay(String sessionId) {
        synchronized (lock) {
            List<AgentEventModel.SessionEvent> list = bySession.get(sessionId);
            return list == null ? new ArrayList<>() : new ArrayList<>(list);
        }
    }

    /**
     * Seq floor of a session: hydrates load a JSONL whose eventIds use the
     * ORIGINAL seq, and ephemerals (stream.chunk) consumed seq without hitting
     * disk - the local seq (a count) is born BEHIND and collides with ids
     * already persisted. The next local append must be born above everything
     * that ever existed.
     */
    public void ensureSeqFloor(String sessionId, long floor) {
        synchronized (lock) {
            long cur = seqBySession.getOrDefault(sessionId, -1L);
            if (floor > cur) seqBySession.put(sessionId, floor);
        }
    }

    /** Last seq assigned to the session (-1 when there are no events). */
    public long lastSeq(String sessionId) {
        synchronized (lock) {
            return seqBySession.getOrDefault(sessionId, -1L);
        }
    }

    /** Drops a session's history (memory). */
    public void drop(String sessionId) {
        synchronized (lock) {
            bySession.remove(sessionId);
            seen.remove(sessionId);
            seenFifo.remove(sessionId);
            seqBySession.remove(sessionId);
        }
    }

    /** Registers a live listener; the returned Runnable unsubscribes it. */
    public Runnable subscribe(Consumer<AgentEventModel.SessionEvent> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    /**
     * Rebuilds a SessionEvent from a persisted flat map (one JSONL line); null
     * when the line is malformed. Used for historical replay without hydrating.
     */
    public static AgentEventModel.SessionEvent fromPersisted(Map<String, Object> flat) {
        if (flat == null) return null;
        String sessionId = flat.get("sessionId") instanceof String s && !s.isEmpty() ? s : null;
        String eventId = flat.get("eventId") instanceof String s && !s.isEmpty() ? s : null;
        String kind = flat.get("kind") instanceof String s && !s.isEmpty() ? s : null;
        Long seq = flat.get("seq") instanceof Number n ? n.longValue() : null;
        Long occurredAt = flat.get("occurredAt") instanceof Number n ? n.longValue() : null;
        if (sessionId == null || eventId == null || kind == null || seq == null || occurredAt == null) return null;
        Map<String, Object> data = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : flat.entrySet()) {
            if (!ENVELOPE_KEYS.contains(e.getKey()) && e.getValue() != null) data.put(e.getKey(), e.getValue());
        }
        return new AgentEventModel.SessionEvent(sessionId, eventId, seq, occurredAt, kind, data);
    }

    // ── manual validation ─────────────────────────────────────────────────────

    private static boolean nonEmptyStr(Object v) {
        return v instanceof String s && !s.isEmpty();
    }

    private static boolean nonNegNumber(Object v) {
        return v instanceof Number n && n.longValue() >= 0;
    }

    private static boolean optStr(Map<String, Object> d, String key) {
        return !d.containsKey(key) || d.get(key) instanceof String;
    }

    private static boolean optNumber(Map<String, Object> d, String key) {
        return !d.containsKey(key) || d.get(key) instanceof Number;
    }

    /** Kind-specific field checks; unknown kinds never reach here. */
    private static boolean validData(String kind, Map<String, Object> d) {
        // every data value must be JSON-safe
        for (Object v : d.values()) {
            if (!jsonSafe(v)) return false;
        }
        switch (kind) {
            case AgentEventModel.TURN_STARTED:
                return d.get("goal") instanceof String;
            case AgentEventModel.MODEL_REQUEST_STATUS: {
                Object s = d.get("status");
                if (!(s instanceof String)) return false;
                switch ((String) s) {
                    case AgentEventModel.MR_STARTED:
                    case AgentEventModel.MR_COMPLETED:
                    case AgentEventModel.MR_FAILED:
                    case AgentEventModel.MR_RETRY:
                    case AgentEventModel.MR_STALLED:
                        break;
                    default:
                        return false;
                }
                return optNumber(d, "attempt") && optNumber(d, "retryDelayMs")
                        && optNumber(d, "errorStatus") && optNumber(d, "tokenCount")
                        && optNumber(d, "toolCallCount") && optStr(d, "error");
            }
            case AgentEventModel.STREAM_CHUNK: {
                Object ch = d.get("channel");
                if (!(AgentEventModel.CH_THOUGHT.equals(ch) || AgentEventModel.CH_TEXT.equals(ch))) return false;
                if (!(d.get("delta") instanceof String) || !(d.get("firstChunk") instanceof Boolean)) return false;
                return optStr(d, "assistantMessageId") && optStr(d, "partId");
            }
            case AgentEventModel.TOOL_LIFECYCLE: {
                Object ph = d.get("phase");
                if (!(AgentEventModel.TL_SCHEDULED.equals(ph) || AgentEventModel.TL_STARTED.equals(ph)
                        || AgentEventModel.TL_COMPLETED.equals(ph) || AgentEventModel.TL_FAILED.equals(ph))) return false;
                if (!nonEmptyStr(d.get("toolCallId")) || !nonEmptyStr(d.get("toolName"))) return false;
                return optStr(d, "output") && optStr(d, "error") && optNumber(d, "durationMs");
            }
            case AgentEventModel.PERMISSION_LIFECYCLE: {
                Object ph = d.get("phase");
                if (!(AgentEventModel.PL_REQUESTED.equals(ph) || AgentEventModel.PL_RESOLVED.equals(ph)
                        || AgentEventModel.PL_DENIED.equals(ph))) return false;
                if (!nonEmptyStr(d.get("requestId")) || !nonEmptyStr(d.get("toolName"))) return false;
                if (!(d.get("riskLevel") instanceof String)) return false;
                if (!(d.get("reason") instanceof String)) return false;
                // sideEffectScope optional: the gate's request signature does not carry it
                return optStr(d, "sideEffectScope") && optStr(d, "toolCallId") && optStr(d, "decision");
            }
            case AgentEventModel.ELICITATION_REQUEST: {
                if (!nonEmptyStr(d.get("requestId"))) return false;
                Object src = d.get("source");
                if (!("ask_user".equals(src) || "permission".equals(src))) return false;
                if (d.containsKey("questions") && !(d.get("questions") instanceof List)) return false;
                return optStr(d, "toolCallId");
            }
            case AgentEventModel.ELICITATION_RESOLVED: {
                if (!nonEmptyStr(d.get("requestId"))) return false;
                Object a = d.get("action");
                if (!("accept".equals(a) || "deny".equals(a) || "cancel".equals(a))) return false;
                return (!d.containsKey("answers") || d.get("answers") instanceof Map) && optStr(d, "denialReason");
            }
            case AgentEventModel.USAGE_DELTA:
                return (!d.containsKey("inputTokens") || nonNegNumber(d.get("inputTokens")))
                        && (!d.containsKey("outputTokens") || nonNegNumber(d.get("outputTokens")));
            case AgentEventModel.MESSAGE_APPENDED:
                return d.get("message") instanceof Map;
            case AgentEventModel.TURN_TERMINAL: {
                Object s = d.get("status");
                if (!(AgentEventModel.TT_SUCCESS.equals(s) || AgentEventModel.TT_INTERRUPTED.equals(s)
                        || AgentEventModel.TT_FAILED.equals(s))) return false;
                return optStr(d, "error") && optNumber(d, "tokenCount") && optNumber(d, "toolCallCount")
                        && optNumber(d, "durationMs")
                        && (!d.containsKey("drainedQueueItemIds") || d.get("drainedQueueItemIds") instanceof List);
            }
            case AgentEventModel.TURN_STEER: {
                Object s = d.get("state");
                if (!("submitting".equals(s) || "steering".equals(s) || "guided".equals(s) || "fellBack".equals(s)))
                    return false;
                return optStr(d, "text") && optStr(d, "sourceCommandId");
            }
            case AgentEventModel.QUEUE_UPDATED: {
                if (!(d.get("queue") instanceof List)) return false;
                for (Object o : (List<?>) d.get("queue")) {
                    if (!(o instanceof Map<?, ?> q)) return false;
                    if (!(q.get("queueItemId") instanceof String) || !(q.get("text") instanceof String)
                            || !nonNegNumber(q.get("position"))) return false;
                }
                return optStr(d, "activeTurnId");
            }
            default:
                return false;
        }
    }

    /** Recursively: null / String / Number / Boolean / Map / List only. */
    private static boolean jsonSafe(Object v) {
        if (v == null || v instanceof String || v instanceof Number || v instanceof Boolean) return true;
        if (v instanceof Map<?, ?> m) {
            for (Object x : m.values()) {
                if (!jsonSafe(x)) return false;
            }
            return true;
        }
        if (v instanceof List<?> l) {
            for (Object x : l) {
                if (!jsonSafe(x)) return false;
            }
            return true;
        }
        return false;
    }
}
