package cn.lineai.engine.agent.loop;

import cn.lineai.core.kernel.time.Cancellable;
import cn.lineai.core.kernel.time.Scheduler;

/**
 * Watches one turn for a silently broken continuation.
 *
 * <p>The engine advances by dispatching one event per hop (start, response, tools finished,
 * resume). A hop that never lands leaves the loop in {@link LoopPhase#AWAITING_MODEL} with no
 * request in flight: the turn looks alive to the UI, but nothing will ever continue it. The
 * watchdog notices that state after a grace period, reports the turn's diagnostics, and re-arms
 * the model call a bounded number of times before failing the turn.</p>
 *
 * <p>It deliberately ignores {@link LoopPhase#AWAITING_CONFIRMATION}: waiting for the user is not
 * a stall. A tool batch that never completes is reported once but never restarted, because
 * re-running a tool can duplicate side effects.</p>
 */
final class LoopWatchdog {

    /** What the watchdog needs from the loop it guards. */
    interface Host {
        /** Current loop snapshot. */
        ToolLoopState state();

        /** True while a model request is streaming. */
        boolean requestInFlight();

        /** Full diagnostic report for one stall. */
        String diagnostics(long idleMs);

        /** Re-arms the model call after a lost continuation. */
        void restart();

        /** Ends the turn after the restart budget is exhausted. */
        void fail(String reason);

        /** Delivers one report to the feature layer. */
        void stalled(String headline, String detail);
    }

    /** How often the loop state is re-checked. */
    private static final long TICK_MS = 5_000;
    /** Grace before a missing continuation counts as lost. */
    private static final long LOST_CONTINUATION_MS = 15_000;
    /** Threshold for reporting a tool batch that never completed. */
    private static final long TOOL_STALL_MS = 10 * 60_000;
    /** Restarts allowed before the turn is failed instead. */
    private static final int MAX_RESTARTS = 2;

    private final Scheduler scheduler;
    private final Host host;
    private boolean armed;
    private boolean insideTick;
    private boolean toolStallReported;
    private int restarts;
    private long lastTouchNanos;
    private Cancellable next;

    LoopWatchdog(Scheduler scheduler, Host host) {
        this.scheduler = scheduler;
        this.host = host;
    }

    /** Arms the watchdog at the beginning of one turn. */
    void arm() {
        armed = true;
        restarts = 0;
        toolStallReported = false;
        lastTouchNanos = System.nanoTime();
        schedule();
    }

    /** Disarms the watchdog when the turn reaches a terminal state. */
    void disarm() {
        armed = false;
        if (next != null) {
            next.cancel();
            next = null;
        }
    }

    /** Records progress; any event that moves the turn counts. */
    void touch() {
        lastTouchNanos = System.nanoTime();
    }

    /** Schedules the next check unless the turn already ended. */
    private void schedule() {
        if (!armed) return;
        next = scheduler.main(TICK_MS, this::tick);
    }

    /** One periodic check; an inline scheduler re-enters once, which the guard absorbs. */
    private void tick() {
        if (!armed || insideTick) return;
        insideTick = true;
        try {
            evaluate((System.nanoTime() - lastTouchNanos) / 1_000_000L);
            // Scheduled inside the guard: an inline scheduler would otherwise re-enter here
            // and recurse until the stack overflowed.
            schedule();
        } finally {
            insideTick = false;
        }
    }

    /**
     * Applies the stall policy for one observed idle duration.
     *
     * @param idleMs milliseconds since the last progress
     */
    void evaluate(long idleMs) {
        if (!armed) return;
        ToolLoopState state = host.state();
        if (state.phase.terminal()) {
            disarm();
            return;
        }
        if (state.phase == LoopPhase.AWAITING_MODEL && !host.requestInFlight()
                && idleMs >= LOST_CONTINUATION_MS) {
            String detail = host.diagnostics(idleMs);
            if (restarts < MAX_RESTARTS) {
                restarts++;
                host.stalled("loop continuation lost", detail);
                host.restart();
                lastTouchNanos = System.nanoTime();
            } else {
                host.stalled("loop continuation lost after restarts", detail);
                host.fail("agent loop stalled: no continuation after " + restarts + " restarts");
                disarm();
            }
            return;
        }
        if (state.phase == LoopPhase.EXECUTING_TOOLS && idleMs >= TOOL_STALL_MS
                && !toolStallReported) {
            toolStallReported = true;
            host.stalled("tool batch has not completed", host.diagnostics(idleMs));
        }
    }
}
