package barfsuite.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Provider presets.
 * All but Anthropic speak the OpenAI-compatible protocol (/chat/completions) -
 * including the local ones (Ollama, LM Studio, vLLM), covering the "big machine"
 * case. All are born disabled and keyless: the operator turns on what they use.
 */
public final class ProviderPresets {
    private ProviderPresets() {}

    /** mask shown by the UI instead of the real key (never the key). */
    public static final String API_KEY_MASK = "••••••••";

    private static final List<AiTypes.Provider> PRESETS = List.of(
            new AiTypes.Provider("glm", "GLM (Z.ai)", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://api.z.ai/api/paas/v4", "", "glm-4.6", "embedding-3", false),
            new AiTypes.Provider("openai", "OpenAI", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://api.openai.com/v1", "", "gpt-4o", "text-embedding-3-small", false),
            new AiTypes.Provider("anthropic", "Anthropic", AiTypes.ProviderKind.ANTHROPIC,
                    "https://api.anthropic.com/v1", "", "claude-sonnet-4-5", "", false),
            new AiTypes.Provider("together", "Together AI", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://api.together.xyz/v1", "", "zai-org/GLM-5.3-Flash", "BAAI/bge-base-en-v1.5", false),
            new AiTypes.Provider("grok", "Grok (xAI)", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://api.x.ai/v1", "", "grok-4", "", false),
            new AiTypes.Provider("deepseek", "DeepSeek", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://api.deepseek.com/v1", "", "deepseek-chat", "", false),
            new AiTypes.Provider("local-ollama", "Local - Ollama", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "http://localhost:11434/v1", "", "llama3.1", "", false),
            new AiTypes.Provider("local-lmstudio", "Local - LM Studio / vLLM", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "http://localhost:1234/v1", "", "local-model", "", false));

    /** The presets as fresh editable providers (empty keys, all disabled). */
    public static List<AiTypes.Provider> all() { return new ArrayList<>(PRESETS); }

    /** Default provider id ("glm") - the first preset, used when nothing is stored. */
    public static String defaultProviderId() { return PRESETS.get(0).id(); }
}
