package cn.lineai.engine.agent.loop;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.core.kernel.time.Cancellable;
import cn.lineai.core.kernel.time.Scheduler;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LoopWatchdogTest {

    /** Scheduler that records delayed work instead of running it, so ticks stay manual. */
    private static final class ManualScheduler implements Scheduler {
        final List<Runnable> delayed = new ArrayList<>();
        public void main(Runnable runnable) { runnable.run(); }
        public void io(Runnable runnable) { runnable.run(); }
        public void compute(Runnable runnable) { runnable.run(); }
        public Cancellable io(long delayMs, Runnable runnable) { delayed.add(runnable); return Cancellable.NONE; }
        public Cancellable main(long delayMs, Runnable runnable) { delayed.add(runnable); return Cancellable.NONE; }
        public boolean isMain() { return false; }
    }

    private static final class Host implements LoopWatchdog.Host {
        LoopPhase phase = LoopPhase.AWAITING_MODEL;
        boolean inFlight;
        int restarts;
        int failures;
        int reports;
        String headline = "";

        public ToolLoopState state() {
            return new ToolLoopState(phase, 0, 10, null, null, "");
        }
        public boolean requestInFlight() { return inFlight; }
        public String diagnostics(long idleMs) { return "report " + idleMs; }
        public void restart() { restarts++; }
        public void fail(String reason) { failures++; }
        public void stalled(String headline, String detail) { reports++; this.headline = headline; }
    }

    @Test public void lostContinuationIsRestartedThenFails() {
        Host host = new Host();
        LoopWatchdog watchdog = new LoopWatchdog(new ManualScheduler(), host);
        watchdog.arm();
        watchdog.evaluate(1_000);
        assertEquals(0, host.restarts);
        watchdog.evaluate(20_000);
        assertEquals(1, host.restarts);
        assertEquals("loop continuation lost", host.headline);
        watchdog.evaluate(20_000);
        assertEquals(2, host.restarts);
        watchdog.evaluate(20_000);
        assertEquals(2, host.restarts);
        assertEquals(1, host.failures);
        assertEquals(3, host.reports);
    }

    @Test public void inFlightRequestIsNotARestart() {
        Host host = new Host();
        host.inFlight = true;
        LoopWatchdog watchdog = new LoopWatchdog(new ManualScheduler(), host);
        watchdog.arm();
        watchdog.evaluate(120_000);
        assertEquals(0, host.restarts);
        assertEquals(0, host.reports);
    }

    @Test public void awaitingConfirmationIsNotAStall() {
        Host host = new Host();
        host.phase = LoopPhase.AWAITING_CONFIRMATION;
        LoopWatchdog watchdog = new LoopWatchdog(new ManualScheduler(), host);
        watchdog.arm();
        watchdog.evaluate(600_000);
        assertEquals(0, host.restarts);
        assertEquals(0, host.failures);
        assertEquals(0, host.reports);
    }

    @Test public void toolBatchStallIsReportedOnceAndNeverRestarted() {
        Host host = new Host();
        host.phase = LoopPhase.EXECUTING_TOOLS;
        LoopWatchdog watchdog = new LoopWatchdog(new ManualScheduler(), host);
        watchdog.arm();
        watchdog.evaluate(60_000);
        assertEquals(0, host.reports);
        watchdog.evaluate(700_000);
        assertEquals(1, host.reports);
        watchdog.evaluate(900_000);
        assertEquals(1, host.reports);
        assertEquals(0, host.restarts);
    }

    @Test public void terminalPhaseDisarms() {
        Host host = new Host();
        host.phase = LoopPhase.COMPLETED;
        LoopWatchdog watchdog = new LoopWatchdog(new ManualScheduler(), host);
        watchdog.arm();
        watchdog.evaluate(60_000);
        assertEquals(0, host.reports);
        assertFalse(host.phase == LoopPhase.AWAITING_MODEL);
    }
}
