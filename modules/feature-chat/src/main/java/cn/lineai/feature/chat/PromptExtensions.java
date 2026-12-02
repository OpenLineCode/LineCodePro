package cn.lineai.feature.chat;

/**
 * Extra workspace guidance supplied by user extensions.
 *
 * <p>These sections never enter the system prompt. They travel inside the durable context message
 * and are re-emitted only when their text changes, so editing an extension or a memory cannot
 * invalidate the cached prompt prefix.</p>
 */
public interface PromptExtensions {

    /**
     * Workspace guidance rendered from user extensions (custom agents and skills).
     *
     * @return extension text for the context message; empty when none are enabled
     */
    String section();

    /** Learning-mode context (memories, history, skill paths); empty when the mode is off. */
    default String learningSection() {
        return "";
    }
}
