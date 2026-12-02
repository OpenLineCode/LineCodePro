package cn.lineai.feature.chat;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.core.kernel.util.Ids;
import cn.lineai.core.model.ContentBlock;
import cn.lineai.core.model.Message;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.core.model.Role;
import cn.lineai.data.api.ModelStore;
import cn.lineai.data.api.SettingsStore;

/**
 * Replaces the oldest history range with one summary once context pressure crosses a threshold.
 *
 * <p>The summary boundary is persisted and only ever moves forward in one deliberate step: no
 * turn re-summarizes the same range, and no turn slides the retained tail. Between two
 * compactions the wire history is therefore append-only, which is what keeps the provider's prompt
 * cache reusable. The summary itself is not injected into the system prompt; it becomes the first
 * message of the derived history under a stable identity, so only the compressed range changes
 * when compaction runs.</p>
 */
final class ContextCompactor {

    /** Pluggable summarization backend; production wiring calls the model. */
    interface Summarizer {
        String summarize(ModelConfig model, String prompt) throws Exception;
    }

    /** Wire history plus the running summary that replaces the summarized range. */
    static final class Result {
        /** Messages actually sent to the model: optional summary plus the retained tail. */
        final List<Message> history;
        /** Persisted summary text; empty when nothing was compacted. */
        final String summary;

        Result(List<Message> history, String summary) {
            this.history = history;
            this.summary = summary == null ? "" : summary;
        }
    }

    private static final String KEY_PREFIX = "context.summary.";
    private static final String BOUNDARY_PREFIX = "context.compactUntil.";
    private static final int SOFT_THRESHOLD_PERCENT = 50;
    private static final int HARD_THRESHOLD_PERCENT = 80;
    private static final int MAX_PROMPT_CHARS = 30_000;
    /** Retained tail budget as a fraction of the context window: one quarter. */
    private static final int RETAIN_DIVISOR = 4;
    /** Below this many rows the retained tail is too small to summarize anything useful. */
    private static final int MIN_LIVE_MESSAGES = 8;

    /** Static utility; not instantiable. */
    private ContextCompactor() {
    }

    /** Settings key holding the persisted summary for one conversation. */
    static String key(String conversationId) {
        return KEY_PREFIX + conversationId;
    }

    /** Settings key holding the seq of the last summarized message for one conversation. */
    static String boundaryKey(String conversationId) {
        return BOUNDARY_PREFIX + conversationId;
    }

    /**
     * Prepares the wire history for the next model turn.
     *
     * <p>Compaction runs only when the derived context is already above the threshold and the
     * persisted boundary can move forward; the returned history is otherwise exactly the previous
     * turn's history plus whatever was appended since, so a provider prefix cache keeps matching.</p>
     *
     * @param model selected model
     * @param models model store used to resolve a dedicated compression model
     * @param settings settings store holding the boundary and summary
     * @param conversationId conversation being prepared
     * @param loaded full persisted history in seq order
     * @param softCompaction true to compact at half the window instead of four fifths
     * @param instruction editable compaction instruction
     * @param summarizer backend that produces the summary text
     * @return the derived history and the summary it starts with
     */
    static Result prepare(ModelConfig model, ModelStore models, SettingsStore settings,
                          String conversationId, List<Message> loaded, boolean softCompaction,
                          String instruction, Summarizer summarizer) {
        int boundary = settings.getInt(boundaryKey(conversationId), 0);
        String summary = settings.get(key(conversationId), "");
        int contextSize = ChatContextLimits.of(model, settings);
        int threshold = softCompaction ? SOFT_THRESHOLD_PERCENT : HARD_THRESHOLD_PERCENT;
        if (model.compressionEnabled && model.compressionAuto
                && ChatTurnConfig.percent(derive(loaded, boundary, summary),
                        contextSize) >= threshold) {
            int next = chooseBoundary(loaded, boundary, contextSize);
            int from = indexAfter(loaded, boundary);
            int to = indexAfter(loaded, next);
            if (next > boundary && to > from
                    && countAfter(loaded, boundary) >= MIN_LIVE_MESSAGES) {
                String text = summarize(model, models, settings, conversationId, instruction,
                        summary, loaded.subList(from, to), summarizer);
                if (!text.isEmpty()) {
                    boundary = next;
                    summary = text;
                    settings.put(boundaryKey(conversationId), String.valueOf(boundary));
                    settings.put(key(conversationId), summary);
                    // The snapshot that was part of the summarized range is gone from the wire
                    // history now, so the next injection must not be suppressed as unchanged.
                    ChatContext.reset(settings, conversationId);
                }
            }
        }
        return new Result(derive(loaded, boundary, summary), summary);
    }

    /**
     * Manual compaction: summarizes everything outside the retained tail regardless of pressure.
     *
     * @param model selected model
     * @param models model store used to resolve a dedicated compression model
     * @param settings settings store holding the boundary and summary
     * @param conversationId conversation being compacted
     * @param loaded full persisted history in seq order
     * @param instruction editable compaction instruction
     * @param summarizer backend that produces the summary text
     * @return true when a summary was produced and persisted
     * @throws Exception when the summarization call fails
     */
    static boolean compactNow(ModelConfig model, ModelStore models, SettingsStore settings,
                              String conversationId, List<Message> loaded, String instruction,
                              Summarizer summarizer) throws Exception {
        if (model == null || loaded.isEmpty()) {
            return false;
        }
        int boundary = settings.getInt(boundaryKey(conversationId), 0);
        int next = chooseBoundary(loaded, boundary, ChatContextLimits.of(model, settings));
        int from = indexAfter(loaded, boundary);
        int to = indexAfter(loaded, next);
        if (next <= boundary || to <= from) {
            return false;
        }
        String summary = settings.get(key(conversationId), "");
        String text = summarize(model, models, settings, conversationId, instruction, summary,
                loaded.subList(from, to), summarizer);
        if (text.isEmpty()) {
            return false;
        }
        settings.put(boundaryKey(conversationId), String.valueOf(next));
        settings.put(key(conversationId), text);
        ChatContext.reset(settings, conversationId);
        return true;
    }

    /** Runs the summarizer against the requested range and returns trimmed text. */
    private static String summarize(ModelConfig model, ModelStore models, SettingsStore settings,
                                    String conversationId, String instruction, String previous,
                                    List<Message> range, Summarizer summarizer) {
        ModelConfig compressor = model;
        if (!model.compressionModelId.isEmpty() && models != null) {
            ModelConfig custom = models.find(model.compressionModelId);
            if (custom != null) compressor = custom;
        }
        try {
            String text = summarizer.summarize(compressor,
                    prompt(instruction, previous, range));
            return text == null ? "" : text.trim();
        } catch (Exception error) {
            // A failed compaction keeps the previous boundary: the next turn retries the same
            // append-only history instead of shipping a half-compacted one.
            System.err.println("Context compaction failed: " + error);
            return "";
        }
    }

    /**
     * Derives the wire history: the optional summary message followed by every row after the
     * persisted boundary.
     *
     * @param loaded full persisted history in seq order
     * @param boundary seq of the last summarized message; zero means nothing compacted
     * @param summary persisted summary text
     * @return messages to send, in order
     */
    static List<Message> derive(List<Message> loaded, int boundary, String summary) {
        List<Message> tail = new ArrayList<>();
        for (Message message : loaded) {
            if (message.seq > boundary) tail.add(message);
        }
        if (summary.isEmpty() || boundary <= 0) {
            return tail.isEmpty() ? loaded : tail;
        }
        List<Message> history = new ArrayList<>(tail.size() + 1);
        history.add(summaryMessage(boundary, summary));
        history.addAll(tail);
        return history;
    }

    /**
     * Builds the stable summary row that replaces the compacted range.
     *
     * <p>Its identity and sequence derive from the boundary, so the same summary always
     * serializes to the same bytes; a new summary is a new boundary and therefore a deliberate,
     * one-time prefix change.</p>
     */
    private static Message summaryMessage(int boundary, String summary) {
        return Message.builder()
                .id("cmp-" + boundary)
                .seq(boundary)
                .role(Role.USER)
                .visibility(Message.Visibility.HIDDEN)
                .status(Message.Status.COMPLETE)
                .addBlock(ContentBlock.text(summary))
                .build();
    }

    /**
     * Chooses the new boundary so the retained tail fits the quarter-window budget.
     *
     * <p>The boundary is snapped forward past raw TOOL rows: the wire history must never open
     * with a tool result whose owning assistant call was summarized away.</p>
     *
     * @param loaded full persisted history in seq order
     * @param boundary current boundary
     * @param contextSize configured context window in tokens
     * @return the new boundary seq, or {@code boundary} when nothing can be compacted
     */
    private static int chooseBoundary(List<Message> loaded, int boundary, int contextSize) {
        // A floor keeps small local models compacting at all; without it the retained budget can
        // exceed the whole window and the boundary could never move.
        int retainTokens = Math.max(512, contextSize / RETAIN_DIVISOR);
        long retainChars = (long) retainTokens * 4L;
        long chars = 0;
        int index = loaded.size();
        while (index > 0 && chars < retainChars) {
            index--;
            Message message = loaded.get(index);
            if (message.seq <= boundary) {
                index++;
                break;
            }
            chars += message.plainText().length() + message.reasoningText().length();
        }
        while (index < loaded.size() && loaded.get(index).role == Role.TOOL) {
            index++;
        }
        if (index <= 0 || index >= loaded.size()) {
            return boundary;
        }
        int candidate = (int) loaded.get(index - 1).seq;
        return Math.max(boundary, candidate);
    }

    /** Index of the first persisted row whose seq is greater than the boundary. */
    private static int indexAfter(List<Message> loaded, int boundary) {
        for (int i = 0; i < loaded.size(); i++) {
            if (loaded.get(i).seq > boundary) return i;
        }
        return loaded.size();
    }

    /** Number of persisted rows after the boundary. */
    private static int countAfter(List<Message> loaded, int boundary) {
        int count = 0;
        for (Message message : loaded) {
            if (message.seq > boundary) count++;
        }
        return count;
    }

    /** Builds the summarization prompt: instruction, previous summary, then truncated messages. */
    private static String prompt(String instruction, String previous, List<Message> messages) {
        StringBuilder out = new StringBuilder();
        String template = instruction == null ? "" : instruction.trim();
        if (!template.isEmpty()) {
            out.append(template).append("\n\n");
        }
        if (!previous.isEmpty()) {
            out.append("Previous summary:\n").append(previous).append("\n\n");
        }
        out.append("Messages:\n");
        for (Message message : messages) {
            String text = message.plainText().trim();
            if (text.isEmpty()) continue;
            if (text.length() > 2000) text = text.substring(0, 2000) + "…";
            out.append('[').append(message.role.wireName()).append("] ")
                    .append(text).append('\n');
            if (out.length() > MAX_PROMPT_CHARS) break;
        }
        return out.toString();
    }
}
