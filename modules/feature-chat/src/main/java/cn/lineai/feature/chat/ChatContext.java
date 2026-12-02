package cn.lineai.feature.chat;

import java.util.List;

import cn.lineai.core.kernel.util.Ids;
import cn.lineai.core.model.ContentBlock;
import cn.lineai.core.model.Message;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.core.model.Role;
import cn.lineai.core.model.TodoItem;
import cn.lineai.data.api.SettingsStore;
import cn.lineai.tool.api.Tool;
import cn.lineai.tool.api.ToolRegistry;

/**
 * Session context injected as durable user messages instead of system prompt edits.
 *
 * <p>The system prompt is frozen, so everything that varies between turns is written here and
 * appended after the retained history. Two snapshots keep the churn small: a state snapshot
 * (model, switches, permission, refused tools, plan) that follows the plan, and a guidance
 * snapshot (workspace extensions and memory) that changes only when the user edits them. Each is
 * emitted only when its own text changed, so an unchanged turn appends nothing and the provider's
 * cached prefix survives.</p>
 */
final class ChatContext {

    /** Settings key prefix holding the last state snapshot per conversation. */
    static final String STATE_KEY = "context.state.";
    /** Settings key prefix holding the last guidance snapshot per conversation. */
    static final String GUIDANCE_KEY = "context.guidance.";
    /** Upper bound on refused tool names listed in one snapshot. */
    private static final int MAX_LISTED_TOOLS = 16;

    private ChatContext() {
    }

    /**
     * Appends whichever session snapshots changed since the last turn.
     *
     * <p>Call it after compaction so a summarized range cannot swallow a fresh snapshot, and
     * before the loop starts so the messages ride the same request.</p>
     *
     * @param chat owning controller
     * @param model selected model
     * @param conversationId conversation receiving the snapshots
     * @param catalog tool catalog of this turn, used to list refused declarations
     * @param history derived history; appended snapshots are added to it in place
     */
    static void injectIfChanged(ChatController chat, ModelConfig model, String conversationId,
                                ToolRegistry catalog, List<Message> history) {
        appendIfChanged(chat, conversationId, history, STATE_KEY,
                buildState(chat, model, catalog));
        appendIfChanged(chat, conversationId, history, GUIDANCE_KEY, buildGuidance(chat));
    }

    /**
     * Forgets both snapshots so the next turn injects fresh ones.
     *
     * <p>Compaction can shadow the messages that carried them; without this reset unchanged text
     * would suppress the replacement and the model would lose the context.</p>
     *
     * @param settings settings store holding the markers
     * @param conversationId conversation whose snapshots were shadowed
     */
    static void reset(SettingsStore settings, String conversationId) {
        settings.put(STATE_KEY + conversationId, "");
        settings.put(GUIDANCE_KEY + conversationId, "");
    }

    /** Appends one hidden user message when its text differs from the stored snapshot. */
    private static void appendIfChanged(ChatController chat, String conversationId,
                                        List<Message> history, String keyPrefix, String text) {
        String key = keyPrefix + conversationId;
        if (text.isEmpty() || text.equals(chat.settings.get(key, ""))) {
            return;
        }
        Message snapshot = Message.builder()
                .id(Ids.prefixed("msg"))
                .conversationId(conversationId)
                .seq(chat.seq++)
                .role(Role.USER)
                .visibility(Message.Visibility.HIDDEN)
                .status(Message.Status.COMPLETE)
                .addBlock(ContentBlock.text(text))
                .times(chat.clock.nowMs(), chat.clock.nowMs())
                .build();
        chat.messages.append(snapshot);
        history.add(snapshot);
        chat.settings.put(key, text);
    }

    /**
     * Renders the volatile session state: model, switches, permission, refused tools and plan.
     *
     * @param chat owning controller
     * @param model selected model
     * @param catalog tool catalog of this turn; null skips the refused-tool listing
     * @return the model-facing state text
     */
    static String buildState(ChatController chat, ModelConfig model, ToolRegistry catalog) {
        StringBuilder out = new StringBuilder("<context>\n");
        if (model != null) {
            out.append("Model: ").append(model.displayName())
                    .append(" (").append(model.protocol.name()).append(")\n");
        }
        if (chat.toolContext != null && chat.toolContext.workspaceRoot() != null) {
            out.append("Workspace: ")
                    .append(chat.toolContext.workspaceRoot().getAbsolutePath()).append('\n');
        }
        out.append("Permission: ").append(ToolModes.mode(chat.settings)).append('\n');
        out.append("Switches: ").append(ToolModes.summary(chat.settings)).append('\n');
        List<String> refused = refusedTools(chat, catalog);
        if (!refused.isEmpty()) {
            out.append("Refused by the current mode: ").append(String.join(", ", refused))
                    .append('\n');
        }
        appendTodos(out, chat.toolContext.todos() == null
                ? null : chat.toolContext.todos().items());
        out.append("</context>");
        return out.toString();
    }

    /**
     * Renders the slow-moving guidance: enabled custom agents, skills and stored memory.
     *
     * @param chat owning controller
     * @return the model-facing guidance text, or an empty string when nothing is configured
     */
    static String buildGuidance(ChatController chat) {
        if (chat.extensions == null) {
            return "";
        }
        String guidance = chat.extensions.section();
        String memory = chat.extensions.learningSection();
        StringBuilder out = new StringBuilder();
        if (guidance != null && !guidance.trim().isEmpty()) {
            out.append("\nWorkspace guidance:\n").append(guidance.trim()).append('\n');
        }
        if (memory != null && !memory.trim().isEmpty()) {
            out.append("\nMemory:\n").append(memory.trim()).append('\n');
        }
        if (out.length() == 0) {
            return "";
        }
        return "<context type=\"workspace-guidance\">" + out + "</context>";
    }

    /** Declared tools the current switches and permission mode would refuse. */
    private static List<String> refusedTools(ChatController chat, ToolRegistry catalog) {
        List<String> names = new java.util.ArrayList<>();
        if (catalog == null) return names;
        for (Tool tool : catalog.all()) {
            if (ToolModes.denyReason(chat.settings, tool) == null) continue;
            names.add(tool.name());
            if (names.size() >= MAX_LISTED_TOOLS) {
                names.add("…");
                break;
            }
        }
        return names;
    }

    /** Renders the current plan; nothing is written when the plan is empty. */
    private static void appendTodos(StringBuilder out, List<TodoItem> items) {
        if (items == null || items.isEmpty()) return;
        out.append("\nPlan:\n");
        for (TodoItem item : items) {
            String marker = item.status == TodoItem.Status.COMPLETED ? "[x]"
                    : item.status == TodoItem.Status.IN_PROGRESS ? "[~]" : "[ ]";
            out.append("- ").append(marker).append(' ').append(item.content).append('\n');
        }
    }
}
