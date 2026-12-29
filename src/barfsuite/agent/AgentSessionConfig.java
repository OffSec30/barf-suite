package barfsuite.agent;

import barfsuite.ai.AiTypes;

import java.util.List;
import java.util.Map;

/**
 * One agent session's configuration.
 */
public record AgentSessionConfig(
        String title,
        String templateId,
        AiTypes.Provider provider,
        String model,
        double temperature,
        int maxIterations,
        /** Tool allowlist; empty means the full sovereign set (the host fills it with AGENT_TOOLS). */
        List<String> tools,
        /** Target host allowlist (suffix match). Empty = everything allowed (with a warning). */
        List<String> scopeHosts,
        String systemPrompt,
        List<String> steps,
        SessionMode mode,
        /** Whether browser_* tools may be registered at all. */
        boolean browserEnabled
) {
    public AgentSessionConfig withMode(SessionMode m) {
        return new AgentSessionConfig(title, templateId, provider, model, temperature, maxIterations,
                tools, scopeHosts, systemPrompt, steps, m, browserEnabled);
    }

    public AgentSessionConfig withTitle(String t) {
        return new AgentSessionConfig(t, templateId, provider, model, temperature, maxIterations,
                tools, scopeHosts, systemPrompt, steps, mode, browserEnabled);
    }

    public AgentSessionConfig withProvider(AiTypes.Provider p) {
        return new AgentSessionConfig(title, templateId, p, model, temperature, maxIterations,
                tools, scopeHosts, systemPrompt, steps, mode, browserEnabled);
    }

    /** Serialized form for persistence (JSON-safe). */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("title", title);
        m.put("templateId", templateId);
        if (provider != null) m.put("providerId", provider.id());
        m.put("model", model);
        m.put("temperature", temperature);
        m.put("maxIterations", maxIterations);
        m.put("tools", tools);
        m.put("scopeHosts", scopeHosts);
        m.put("systemPrompt", systemPrompt);
        m.put("steps", steps);
        m.put("mode", mode.name());
        m.put("browserEnabled", browserEnabled);
        return m;
    }
}
