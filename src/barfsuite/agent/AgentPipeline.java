package barfsuite.agent;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The tool execution pipeline. The engine calls the static execute(); the tool
 * side implements the body and owns AgentToolRegistry.
 *
 * Order of operations (fixed):
 *  1. ask_user: delete the "answers" key from model-supplied args (no self-answering).
 *  2. Unknown tool → error observation listing valid names.
 *  3. Allowlist check → FORA DA ALLOWLIST error observation.
 *  4. Permission gate: mode auto-allow emits "permission.lifecycle resolved allow"
 *     (audit) without a card; otherwise requested → wait → resolved/denied.
 *  5. Strict runtime validation of args against the tool's schema.
 *  6. Execute raced against timeoutMs (0 = unbounded, used by ask_user).
 *  7. ElicitationNeeded → elicitation.request → wait answers → re-run with
 *     runtime-injected answers (never model-seeded) under the same timeout.
 *  8. applyResultBudget: byte-exact UTF-8 truncation to maxOutputBytes with an
 *     honest truncation suffix + head-lines preview.
 */
public final class AgentPipeline {
    private AgentPipeline() {}

    /** One registered tool: spec + handler. The registry maps name → this. */
    public record RegisteredTool(AgentToolModel.ToolSpec spec, AgentToolModel.Handler handler) {}

    /** Event emission into the session's stream (engine provides; adds sessionId/eventId/seq). */
    public interface Emitter { void emit(String kind, Map<String, Object> data); }

    /** Ask the operator to allow one tool call. Blocks; returns the decision. */
    interface PermissionGate {
        record Decision(boolean allowed, boolean alwaysAllowThisSession) {}
        Decision request(String requestId, String toolName, String approvalReason, String riskLevel);
    }

    /** Ask the operator elicitation questions. Blocks; returns answers by question text. */
    interface ElicitationGate {
        Map<String, String> ask(String requestId, List<Map<String, Object>> questions);
    }

    /** Everything one pipeline execution needs. */
    public interface Env {
        String sessionId();
        Emitter emitter();
        PermissionGate permissionGate();
        ElicitationGate elicitationGate();
        SessionMode mode();
        /** Session-scoped "always allow" set (mutable; permission decisions may add to it). */
        Set<String> allowAlways();
        /** name → registered tool (allowlist is config.tools; empty means direct chat, never called). */
        Map<String, RegisteredTool> catalog();
        List<String> allowlist();
        AiApiAbort abort();
        AgentToolModel.HostContext hostContext();
    }

    /** Alias so tools/engine share one abort type. */
    public interface AiApiAbort { void abort(); boolean aborted(); }

    /** Execute one tool call; returns the observation string for the model. Never throws. */
    public static String execute(String toolCallId, String toolName, Map<String, Object> args, Env env) {
        return AgentToolRegistry.executeToolPipeline(toolCallId, toolName, args, env);
    }
}
