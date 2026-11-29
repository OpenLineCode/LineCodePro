package cn.lineai.engine.local;

/**
 * JNI entry points for the bundled llama.cpp backend.
 *
 * <p>The shared library is resolved lazily so a missing or broken native runtime degrades into a
 * diagnosable {@link #unavailableReason()} instead of poisoning this class with a failed static
 * initializer. Callers must check {@link #isAvailable()} or call {@link #requireAvailable()}
 * before invoking the native methods.</p>
 */
public final class NativeLlamaEngine {

    /**
     * Progress and cancellation hooks invoked from the native generation loop. Implementations
     * must be cheap and must not re-enter the engine.
     */
    public interface Callback {

        /**
         * Receives one generated text piece as it is produced.
         *
         * @param piece incrementally decoded text fragment
         */
        void onPiece(String piece);

        /**
         * Reports model loading progress.
         *
         * @param percent progress from 0 to 100
         */
        void onLoadProgress(int percent);

        /**
         * Polled by the native loop between tokens.
         *
         * @return true to request cancellation of the running generation
         */
        boolean isCancelled();
    }

    /**
     * Loads the JNI library exactly once and retains the failure instead of throwing, so later
     * attempts can report the original dlopen or symbol error.
     */
    private static final class Library {

        static final Throwable FAILURE;

        static {
            Throwable failure = null;
            try {
                System.loadLibrary("linecode_local_model");
            } catch (Throwable error) {
                failure = error;
            }
            FAILURE = failure;
        }

        /** Not instantiable; the holder only owns the load result. */
        private Library() {
        }
    }

    /** Not instantiable; the engine exposes static native entry points only. */
    private NativeLlamaEngine() {
    }

    /**
     * Reports whether the native backend library was loaded successfully.
     *
     * @return true when the JNI library is available for native calls
     */
    public static boolean isAvailable() {
        return Library.FAILURE == null;
    }

    /**
     * Describes why the native backend is unavailable.
     *
     * @return the original loader message, or an empty string when the backend is available
     */
    public static String unavailableReason() {
        Throwable failure = Library.FAILURE;
        if (failure == null) {
            return "";
        }
        String message = failure.getMessage();
        return message == null || message.isEmpty()
                ? failure.getClass().getSimpleName() : message;
    }

    /**
     * Fails with a descriptive exception when the native backend did not load.
     *
     * @throws IllegalStateException when the JNI library is unavailable, carrying the loader error
     */
    public static void requireAvailable() {
        if (!isAvailable()) {
            throw new IllegalStateException(
                    "local model backend unavailable: " + unavailableReason(), Library.FAILURE);
        }
    }

    /**
     * Queries the native backend for its build configuration.
     *
     * @return human-readable runtime description (backend version, acceleration in use)
     */
    public static native String nativeRuntimeInfo();

    /**
     * Runs one synchronous generation over a transcript. The call blocks until the transcript is
     * consumed, the token budget is reached, or the callback requests cancellation.
     *
     * @param modelPath file path of the local GGUF model
     * @param roles parallel array of role names, one per transcript entry
     * @param contents parallel array of message contents, one per transcript entry
     * @param maxTokens upper bound on generated tokens for this call
     * @param contextSize context window the model was configured with
     * @param gpuLayers number of layers to offload to the GPU; zero disables offload
     * @param callback streaming and cancellation hooks; must not be null
     * @return generated token identifiers, empty when cancelled or when nothing was produced
     */
    public static native int[] nativeGenerate(
            String modelPath,
            String[] roles,
            String[] contents,
            int maxTokens,
            int contextSize,
            int gpuLayers,
            Callback callback);
}
