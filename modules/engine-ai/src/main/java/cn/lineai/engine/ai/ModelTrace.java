package cn.lineai.engine.ai;

/**
 * Bounded record of the last model call's wire bodies.
 *
 * <p>The loop watchdog needs the exact request and response that preceded a stall. Keeping a
 * bounded trace here avoids re-serializing the request in the engine and avoids holding an
 * unbounded stream in memory: only the request body and the tail of the response are retained,
 * both capped, and both replaced by the next call.</p>
 */
public final class ModelTrace {

    /** Maximum retained characters for each body. */
    private static final int LIMIT = 16_384;

    /** One completed call's bodies, captured when the call terminated. */
    public static final class Snapshot {
        /** Request body sent to the provider. */
        public final String request;
        /** Response body (SSE lines) as received, tail-capped. */
        public final String response;
        /** Wall-clock time the call terminated. */
        public final long at;

        Snapshot(String request, String response, long at) {
            this.request = request == null ? "" : request;
            this.response = response == null ? "" : response;
            this.at = at;
        }
    }

    private String request = "";
    private final StringBuilder response = new StringBuilder();
    private volatile Snapshot snapshot;

    /** Starts recording one call; clears the previous response tail. */
    public synchronized void begin(String body) {
        request = cut(body, LIMIT);
        response.setLength(0);
    }

    /** Appends one received chunk, keeping only the tail of the budget. */
    public synchronized void chunk(String raw) {
        if (raw == null || raw.isEmpty()) return;
        response.append(raw);
        if (response.length() > LIMIT) {
            response.delete(0, response.length() - LIMIT);
        }
    }

    /** Publishes the completed call as the latest snapshot. */
    public synchronized void end() {
        snapshot = new Snapshot(request, response.toString(), System.currentTimeMillis());
    }

    /**
     * Returns the latest completed call, or null before the first call terminates.
     *
     * @return immutable snapshot of the last call's bodies
     */
    public Snapshot last() {
        return snapshot;
    }

    /** Truncates one body to the retention limit, keeping its head. */
    private static String cut(String body, int limit) {
        if (body == null) return "";
        return body.length() <= limit ? body : body.substring(0, limit) + "…[truncated]";
    }
}
