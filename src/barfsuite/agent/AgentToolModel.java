package barfsuite.agent;

import java.util.List;
import java.util.Map;

/**
 * Tool registry types.
 * metadata block. Public schema goes to the model; runtime validation uses the
 * same shape (the JSON schema is the single source of truth here).
 */
public final class AgentToolModel {
    private AgentToolModel() {}

    public enum RiskLevel { LOW, MEDIUM, HIGH }

    public enum SideEffectScope { NONE, WORKSPACE, NETWORK, SESSION, USER_INTERACTION }

    /**
     * One tool's contract. inputSchemaJson is a JSON-Schema-ish object the model
     * sees; args at runtime are a Map<String,Object> validated against it.
     */
    public record ToolSpec(
            String name,
            String description,
            String inputSchemaJson,
            boolean readOnly,
            boolean destructive,
            RiskLevel riskLevel,
            SideEffectScope sideEffectScope,
            boolean needsApproval,
            String approvalReason,
            long timeoutMs,
            int maxOutputBytes
    ) {}

    /**
     * Executes one tool call. Returns the observation for the model (already the
     * value; the pipeline applies the result budget). Throws on failure - the
     * pipeline converts to a failed observation. Throwing {@link ElicitationNeeded}
     * triggers the 2-pass elicitation flow.
     */
    public interface Handler {
        Object execute(Map<String, Object> args, HostContext ctx) throws Exception;
    }

    /** What a handler can reach while executing. {@code abort} is the current
     *  turn's abort handle (null outside a turn), so long-running handlers such
     *  as dispatch_agent can stop their work when the mission is aborted. */
    public record HostContext(String sessionId, AgentHosts hosts, AgentRuntimeSupport support,
                              barfsuite.ai.AiApi.AbortHandle abort) {}

    /** The model tried to ask the operator a question - 2-pass elicitation. */
    public static class ElicitationNeeded extends RuntimeException {
    public static final long serialVersionUID = 4557193324721886589L;
        public final List<Map<String, Object>> questions; // {question, header, options:[{label,description}], multiSelect}
        public ElicitationNeeded(List<Map<String, Object>> questions) {
            super("requires user answers before execution");
            this.questions = questions;
        }
    }

    /** The model tried to self-answer ask_user - the runtime strips the answers key. */
    public static final String ASK_USER_TOOL = "ask_user";
}
