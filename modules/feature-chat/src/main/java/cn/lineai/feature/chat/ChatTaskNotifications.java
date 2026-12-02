package cn.lineai.feature.chat;

import cn.lineai.core.service.TaskNotifier;

/**
 * Gates task transition notifications for one chat controller.
 *
 * <p>Only a root controller notifies: a sub agent runs inside the root task, so its transitions
 * must not raise alerts of their own. Terminal transitions are reported at most once per
 * generation, because stopping a turn can deliver both the cancellation and the loop's own
 * finish event.</p>
 */
final class ChatTaskNotifications {

    private final java.util.function.BooleanSupplier subAgent;
    private TaskNotifier notifier;
    private int reportedGeneration = Integer.MIN_VALUE;

    /**
     * Creates the gate for one controller.
     *
     * @param subAgent reports whether the controller drives a sub agent conversation
     */
    ChatTaskNotifications(java.util.function.BooleanSupplier subAgent) {
        this.subAgent = subAgent;
    }

    /**
     * Attaches the platform sink; a null value leaves task notifications disabled.
     *
     * @param sink notification sink owned by the platform layer
     */
    void attach(TaskNotifier sink) {
        this.notifier = sink;
    }

    /**
     * Reports a task that produced its final answer.
     *
     * @param generation generation counter of the finished turn
     */
    void completed(int generation) {
        report(generation, TaskNotifier.Kind.COMPLETED);
    }

    /**
     * Reports a task that failed, was stopped or exhausted its tool budget.
     *
     * @param generation generation counter of the finished turn
     */
    void interrupted(int generation) {
        report(generation, TaskNotifier.Kind.INTERRUPTED);
    }

    /** Reports a tool batch parked until the user approves or denies it. */
    void confirmation() {
        if (notifier == null || subAgent.getAsBoolean()) {
            return;
        }
        notifier.notify(TaskNotifier.Kind.NEEDS_CONFIRMATION);
    }

    /** Forwards one terminal transition unless it was already reported for this generation. */
    private void report(int generation, TaskNotifier.Kind kind) {
        if (notifier == null || subAgent.getAsBoolean() || reportedGeneration == generation) {
            return;
        }
        reportedGeneration = generation;
        notifier.notify(kind);
    }
}
