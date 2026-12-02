package cn.lineai.feature.chat;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.core.kernel.util.Ids;
import cn.lineai.core.model.ContentBlock;
import cn.lineai.core.model.Message;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.core.model.Role;
import cn.lineai.core.model.TodoItem;
import cn.lineai.core.model.UiPreferences;
import cn.lineai.tool.api.ToolRegistry;

/**
 * End-of-turn plan check: a finished turn with unfinished plan items wakes the agent once more.
 *
 * <p>The check is a durable hidden user message appended after the retained history, never a
 * system-prompt edit, so the next request stays append-only and keeps the cached prefix. Wake-ups
 * are capped between two user messages and stop as soon as no plan item is open.</p>
 */
final class ChatTodoWake {

    /** Automatic wake-ups allowed between two user messages. */
    static final int MAX_WAKES = 2;

    private ChatTodoWake() {
    }

    /**
     * Wakes the agent when the finished turn left plan items open.
     *
     * @param chat controller whose finished turn left the plan open
     */
    static void wake(ChatController chat) {
        if (chat.engine != null || chat.starting || chat.conversationId.isEmpty()
                || !chat.agentId.isEmpty() || chat.toolContext.todos() == null) {
            return;
        }
        final List<TodoItem> open = new ArrayList<>();
        for (TodoItem item : chat.toolContext.todos().items()) {
            if (item.status != TodoItem.Status.COMPLETED) open.add(item);
        }
        if (open.isEmpty()) {
            chat.todoWakeCount = 0;
            return;
        }
        final ModelConfig model = chat.modelConfig();
        if (chat.todoWakeCount >= MAX_WAKES || model == null) {
            return;
        }
        chat.todoWakeCount++;
        final int generation = ++chat.generationSeq;
        final String target = chat.conversationId;
        chat.scheduler.io(() -> {
            if (generation != chat.generationSeq || target.isEmpty()) {
                return;
            }
            List<Message> loaded = chat.messages.load(target);
            StringBuilder body = new StringBuilder("(todo check - not from the user)\n");
            body.append("The plan still has unfinished items:\n");
            for (TodoItem item : open) {
                body.append("- ").append(item.content).append('\n');
            }
            body.append("Continue the task, or update the plan when an item is complete.");
            long now = chat.clock.nowMs();
            Message notice = Message.builder()
                    .id(Ids.prefixed("msg"))
                    .conversationId(target)
                    .seq(chat.seq++)
                    .role(Role.USER)
                    .visibility(Message.Visibility.HIDDEN)
                    .status(Message.Status.COMPLETE)
                    .addBlock(ContentBlock.text(body.toString()))
                    .times(now, now)
                    .build();
            chat.messages.append(notice);
            loaded.add(notice);
            boolean softCompaction = Boolean.parseBoolean(
                    chat.settings.get(UiPreferences.Field.SOFT_COMPACTION.key, "true"));
            final ContextCompactor.Result context = ContextCompactor.prepare(model, chat.models,
                    chat.settings, target, loaded, softCompaction,
                    chat.prompts.compactionTemplate(),
                    new cn.lineai.engine.ai.ModelProbe()::complete);
            ChatContext.injectIfChanged(chat, model, target,
                    ToolModes.catalog(chat.toolCatalog, model), context.history);
            chat.events.post(() -> chat.beginGeneration(notice, context.history, model,
                    generation, target));
        });
    }
}
