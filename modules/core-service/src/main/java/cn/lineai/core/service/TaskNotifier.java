package cn.lineai.core.service;

/**
 * Reports user-facing task transitions that deserve a system notification.
 *
 * <p>The chat feature emits one call per transition; the platform implementation decides from the
 * stored notification switches whether anything is posted, so callers never read preferences or
 * touch Android notification APIs.</p>
 */
public interface TaskNotifier {

    /** Task transition that can raise a notification. */
    enum Kind {
        /** The task produced its final answer. */
        COMPLETED,
        /** The task failed, was stopped or ran out of tool budget. */
        INTERRUPTED,
        /** The task parked a tool batch until the user approves or denies it. */
        NEEDS_CONFIRMATION
    }

    /**
     * Sends the notification for one transition, provided the matching switch is enabled and the
     * system permits notifications.
     *
     * @param kind transition that occurred
     */
    void notify(Kind kind);
}
