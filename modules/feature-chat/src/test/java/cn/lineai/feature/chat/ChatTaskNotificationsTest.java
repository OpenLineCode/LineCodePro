package cn.lineai.feature.chat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

import cn.lineai.core.service.TaskNotifier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ChatTaskNotificationsTest {

    private final List<TaskNotifier.Kind> sent = new ArrayList<>();

    @Test
    public void reportsEachTransitionKind() {
        ChatTaskNotifications gate = gate(false);

        gate.completed(1);
        gate.interrupted(2);
        gate.confirmation();

        assertEquals(Arrays.asList(TaskNotifier.Kind.COMPLETED,
                TaskNotifier.Kind.INTERRUPTED, TaskNotifier.Kind.NEEDS_CONFIRMATION), sent);
    }

    @Test
    public void terminalTransitionIsReportedOncePerGeneration() {
        ChatTaskNotifications gate = gate(false);

        gate.interrupted(7);
        gate.completed(7);

        assertEquals(1, sent.size());
        assertEquals(TaskNotifier.Kind.INTERRUPTED, sent.get(0));
    }

    @Test
    public void aNewGenerationReportsAgain() {
        ChatTaskNotifications gate = gate(false);

        gate.completed(3);
        gate.completed(4);

        assertEquals(2, sent.size());
    }

    @Test
    public void subAgentControllersNeverNotify() {
        ChatTaskNotifications gate = gate(true);

        gate.completed(1);
        gate.interrupted(2);
        gate.confirmation();

        assertTrue(sent.isEmpty());
    }

    @Test
    public void detachedGateIgnoresTransitions() {
        ChatTaskNotifications gate = new ChatTaskNotifications(() -> false);

        gate.completed(1);
        gate.confirmation();

        assertTrue(sent.isEmpty());
    }

    private ChatTaskNotifications gate(boolean subAgent) {
        ChatTaskNotifications gate = new ChatTaskNotifications(() -> subAgent);
        gate.attach(sent::add);
        return gate;
    }
}
