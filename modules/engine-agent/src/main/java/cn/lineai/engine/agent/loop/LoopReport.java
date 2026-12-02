package cn.lineai.engine.agent.loop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import cn.lineai.engine.ai.ModelTrace;

/**
 * Formats the diagnostic report the watchdog writes when a turn stops making progress.
 *
 * <p>A report is meant to be read offline: it names the phase the loop stuck in, the last event
 * it dispatched, every thread with its top frames, and the request and response bodies of the
 * call that preceded the stall. Both bodies are truncated by the trace itself, and the thread
 * section has its own cap so one deep stack cannot crowd out the rest.</p>
 */
final class LoopReport {

    private static final int MAX_THREADS = 40;
    private static final int MAX_FRAMES = 10;
    private static final int MAX_CHARS = 12_000;

    private LoopReport() {
    }

    /**
     * Builds one stall report.
     *
     * @param state loop snapshot at the moment of the detection
     * @param lastEvent simple name of the last event the loop dispatched
     * @param historySize number of messages the loop had replayed
     * @param idleMs milliseconds since the last observed progress
     * @param trace last completed model call, or null when the transport kept none
     * @return the formatted report
     */
    static String build(ToolLoopState state, String lastEvent, int historySize, long idleMs,
                        ModelTrace.Snapshot trace) {
        StringBuilder out = new StringBuilder("Agent loop watchdog report\n");
        out.append("phase: ").append(state.phase)
                .append("  toolCallsUsed: ").append(state.toolCallsUsed)
                .append("  maxToolCalls: ").append(state.maxToolCalls)
                .append("  pending: ").append(state.pending.size())
                .append("  history: ").append(historySize)
                .append("  idleMs: ").append(idleMs)
                .append("  lastEvent: ").append(lastEvent).append('\n');
        if (!state.pending.isEmpty()) {
            out.append("pending calls: ");
            for (int i = 0; i < state.pending.size(); i++) {
                if (i > 0) out.append(", ");
                out.append(state.pending.get(i).name).append('#').append(state.pending.get(i).id);
            }
            out.append('\n');
        }
        out.append("\nthreads:\n").append(threadDump());
        out.append("\nrequest:\n").append(trace == null ? "(not captured)" : trace.request);
        out.append("\n\nresponse:\n").append(trace == null ? "(not captured)" : trace.response);
        return out.toString();
    }

    /** Formats every live thread with its state and top frames, capped by count and size. */
    private static String threadDump() {
        List<Map.Entry<Thread, StackTraceElement[]>> entries =
                new ArrayList<>(Thread.getAllStackTraces().entrySet());
        entries.sort(Comparator.comparing(entry -> entry.getKey().getName()));
        StringBuilder out = new StringBuilder();
        int threads = 0;
        for (Map.Entry<Thread, StackTraceElement[]> entry : entries) {
            if (threads++ >= MAX_THREADS || out.length() > MAX_CHARS) break;
            Thread thread = entry.getKey();
            out.append('"').append(thread.getName()).append("\" ").append(thread.getState())
                    .append('\n');
            StackTraceElement[] frames = entry.getValue();
            for (int i = 0; i < Math.min(MAX_FRAMES, frames.length); i++) {
                out.append("    at ").append(frames[i]).append('\n');
            }
        }
        return out.toString();
    }
}
