package cn.lineai.engine.prompt;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Provides the frozen prompt text the chat loop sends as its system prompt.
 *
 * <p>The system prompt is a single packaged asset with no placeholders: every request of a
 * conversation carries byte-identical text, which is what lets the provider reuse its cached
 * prefix and what keeps the cached prefix valid across turns. Everything that can vary (session
 * switches, permission level, plan, memory, model identity) travels as a separate context message
 * appended to the history instead, so a change there never rewrites the first token of the
 * request.</p>
 */
public final class SystemPromptAssembler {

    private final PromptStore prompts;

    /**
     * Creates an assembler over the prompt store.
     *
     * @param prompts source of packaged and user-edited templates
     */
    public SystemPromptAssembler(PromptStore prompts) {
        this.prompts = prompts;
    }

    /**
     * Returns the static system prompt sent with every chat request.
     *
     * <p>No runtime value is interpolated: the asset contains no placeholders, and a user-edited
     * override is still one constant string for the whole conversation.</p>
     *
     * @return the frozen system prompt text
     */
    public String staticPrompt() {
        return prompts.current(PromptId.SYSTEM_PROMPT);
    }

    /**
     * Returns the frozen minimal prompt used when minimal mode is enabled.
     *
     * <p>It is a second constant asset rather than an edit of {@link #staticPrompt()}; toggling
     * minimal mode is a deliberate new prompt, not a per-turn variation.</p>
     *
     * @return the minimal system prompt text
     */
    public String minimalPrompt() {
        return prompts.current(PromptId.MINIMAL_PROMPT);
    }

    /**
     * Returns the editable compaction instruction; the asset is the only copy.
     *
     * @return current compaction template text
     */
    public String compactionTemplate() {
        return prompts.current(PromptId.CONTEXT_COMPACTION);
    }

    /**
     * Wraps a stored compaction summary with the provider-facing prefix.
     *
     * @param summary stored compaction summary text
     * @return rendered summary wrapped in its prefix
     */
    public String summary(String summary) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("SUMMARY", safe(summary));
        return PromptRenderer.render(PromptId.CONTEXT_COMPACTION_SUMMARY_PREFIX,
                prompts.current(PromptId.CONTEXT_COMPACTION_SUMMARY_PREFIX), values);
    }

    /** Null-safe pass-through that maps null to the empty string. */
    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
