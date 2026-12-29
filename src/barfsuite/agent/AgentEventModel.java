package barfsuite.agent;

import java.util.Map;

/**
 * The agent's event taxonomy. Every fact that happens is one of these; nothing
 * is mutated, everything is appended.
 *
 * data values are only String, Number, Boolean, Map or List - serializable as JSON.
 */
public final class AgentEventModel {
    private AgentEventModel() {}

    // kinds
    public static final String TURN_STARTED = "turn.started";
    public static final String MODEL_REQUEST_STATUS = "model.request.status";
    public static final String STREAM_CHUNK = "stream.chunk";
    public static final String TOOL_LIFECYCLE = "tool.lifecycle";
    public static final String PERMISSION_LIFECYCLE = "permission.lifecycle";
    public static final String ELICITATION_REQUEST = "elicitation.request";
    public static final String ELICITATION_RESOLVED = "elicitation.resolved";
    public static final String USAGE_DELTA = "usage.delta";
    public static final String MESSAGE_APPENDED = "message.appended";
    public static final String TURN_TERMINAL = "turn.terminal";
    public static final String TURN_STEER = "turn.steer";
    public static final String QUEUE_UPDATED = "queue.updated";

    public record SessionEvent(String sessionId, String eventId, long seq, long occurredAt,
                               String kind, Map<String, Object> data) {
        public String str(String key) { Object v = data.get(key); return v == null ? null : String.valueOf(v); }
        public Number num(String key) { Object v = data.get(key); return v instanceof Number n ? n : null; }
    }

    /** stream.chunk channel values. */
    public static final String CH_THOUGHT = "thought";
    public static final String CH_TEXT = "text";

    /** model.request.status status values. */
    public static final String MR_STARTED = "model_request_started";
    public static final String MR_COMPLETED = "model_request_completed";
    public static final String MR_FAILED = "model_request_failed";
    public static final String MR_RETRY = "model_retry_scheduled";
    public static final String MR_STALLED = "stream_stalled";

    /** tool.lifecycle phase values. */
    public static final String TL_SCHEDULED = "scheduled";
    public static final String TL_STARTED = "started";
    public static final String TL_COMPLETED = "completed";
    public static final String TL_FAILED = "failed";

    /** permission.lifecycle phase values. */
    public static final String PL_REQUESTED = "requested";
    public static final String PL_RESOLVED = "resolved";
    public static final String PL_DENIED = "denied";

    /** turn.terminal status values. */
    public static final String TT_SUCCESS = "success";
    public static final String TT_INTERRUPTED = "interrupted";
    public static final String TT_FAILED = "failed";
}
