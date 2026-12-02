package cn.lineai.engine.agent.loop;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.core.kernel.error.DomainException;
import cn.lineai.core.kernel.error.ErrorCode;
import cn.lineai.core.kernel.observe.Observable;
import cn.lineai.core.kernel.time.Cancellable;
import cn.lineai.core.kernel.time.Scheduler;
import cn.lineai.core.kernel.util.Ids;
import cn.lineai.core.model.ContentBlock;
import cn.lineai.core.model.Message;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.core.model.Role;
import cn.lineai.core.model.ToolCallRecord;
import cn.lineai.engine.ai.ModelClient;
import cn.lineai.engine.ai.ModelTrace;
import cn.lineai.engine.protocol.ChatRequest;
import cn.lineai.engine.protocol.ReasoningSpec;
import cn.lineai.engine.protocol.StreamEvent;
import cn.lineai.engine.protocol.ToolCallDraft;
import cn.lineai.engine.protocol.ToolCallMerger;
import cn.lineai.engine.protocol.ToolSchema;
import cn.lineai.tool.api.BackgroundTasks;
import cn.lineai.tool.api.Tool;
import cn.lineai.tool.api.ToolCall;
import cn.lineai.tool.api.ToolContext;
import cn.lineai.tool.api.ToolJson;
import cn.lineai.tool.api.RuntimeEvent;
import cn.lineai.tool.api.RuntimeInbox;
import cn.lineai.tool.api.ToolRegistry;
import cn.lineai.tool.api.ToolResult;

/** Drives the tool loop: model stream -> tool batch -> model stream ... until a final answer. */
public final class ToolLoopEngine implements Cancellable {

    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_DELAY_MS = 800;

    private final ModelClient client;
    private final ToolRegistry tools;
    private final ToolContext toolContext;
    private final Scheduler scheduler;
    private final ToolLoopDecider decider = new ToolLoopDecider();
    private final ToolCallMerger merger = new ToolCallMerger();
    private final Observable<ToolLoopState> observable;

    private java.util.function.Consumer<TimelineEvent> listener;
    private ArrayList<Message> history = new ArrayList<>();
    private String conversationId = "loop";
    private ModelConfig model;
    private String systemPrompt = "";
    private ReasoningSpec reasoning;
    private Cancellable generation;
    private StringBuilder text;
    private final StringBuilder reasoningText = new StringBuilder();
    private ToolGate gate;
    private final LoopWatchdog watchdog;
    private volatile String lastEvent = "";
    private boolean cancelled;
    private long requestStartedNanos;
    private long firstDeltaNanos;
    private int promptTokens;
    private int completionTokens;
    private int cachedTokens;

    public ToolLoopEngine(ModelClient client, ToolRegistry tools, ToolContext toolContext,
                          Scheduler scheduler, int maxToolCalls) {
        this.client = client;
        this.tools = tools;
        this.toolContext = toolContext;
        this.scheduler = scheduler;
        this.observable = new Observable<>(ToolLoopState.idle(maxToolCalls));
        this.watchdog = new LoopWatchdog(scheduler, new LoopWatchdog.Host() {
            @Override public ToolLoopState state() { return observable.value(); }
            @Override public boolean requestInFlight() { return generation != null; }
            @Override public String diagnostics(long idleMs) { return ToolLoopEngine.this.diagnostics(idleMs); }
            @Override public void restart() { dispatch(new ToolLoopEvent.Resume()); }
            @Override public void fail(String reason) {
                dispatch(new ToolLoopEvent.Failed(
                        new DomainException(ErrorCode.UNKNOWN, reason)));
            }
            @Override public void stalled(String headline, String detail) {
                emit(new TimelineEvent.LoopStalled(headline, detail));
            }
        });
    }

    /** Diagnostic report of the current loop, used by the watchdog and by batch failures. */
    private String diagnostics(long idleMs) {
        ModelTrace trace = client.trace();
        return LoopReport.build(observable.value(), lastEvent, history.size(), idleMs,
                trace == null ? null : trace.last());
    }

    public Observable<ToolLoopState> state() {
        return observable;
    }

    /**
     * Registers the single consumer of this loop's {@link TimelineEvent} stream; events arrive
     * on the producing thread (the io pool for stream deltas and retries, the caller for
     * cancellation), so a consumer that touches views must marshal onto main while preserving
     * production order.
     *
     * @param value the consumer; null disables delivery
     */
    public void listen(java.util.function.Consumer<TimelineEvent> value) {
        listener = value;
    }

    /**
     * Starts one turn without a tool gate; every declared tool is executable.
     *
     * @param model selected model
     * @param history derived history to replay
     * @param conversationId stable conversation identity used as the cache routing key
     * @param systemPrompt static system prompt
     * @param reasoning reasoning behaviour of this turn
     */
    public void start(ModelConfig model, List<Message> history, String conversationId,
                      String systemPrompt, ReasoningSpec reasoning) {
        start(model, history, conversationId, systemPrompt, reasoning, null);
    }

    /**
     * Starts one turn with an admission gate for tools the current session mode forbids.
     *
     * @param model selected model
     * @param history derived history to replay
     * @param conversationId stable conversation identity used as the cache routing key
     * @param systemPrompt static system prompt
     * @param reasoning reasoning behaviour of this turn
     * @param toolGate per-call admission check, or null to allow every declared tool
     */
    public void start(ModelConfig model, List<Message> history, String conversationId,
                      String systemPrompt, ReasoningSpec reasoning, ToolGate toolGate) {
        this.gate = toolGate;
        this.model = model;
        this.history = history == null ? new ArrayList<Message>() : new ArrayList<>(history);
        this.conversationId = conversationId == null ? "loop" : conversationId;
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        this.reasoning = reasoning;
        watchdog.arm();
        // The loop's history is ordered by list position; the persisted seq is assigned
        // once, by the feature pipeline when a row is delivered.
        if (toolContext.backgrounds() == null) {
            dispatch(new ToolLoopEvent.Start());
            return;
        }
        // Notices from tasks that finished while the loop was idle ride along with the first
        // request; the drain may poll remote tasks, so it runs on IO.
        scheduler.io(() -> {
            if (cancelled) return;
            injectNotices();
            dispatch(new ToolLoopEvent.Start());
        });
    }

    public void confirm(boolean allowed) {
        dispatch(new ToolLoopEvent.ConfirmAnswered(allowed));
    }

    @Override public void cancel() {
        cancelled = true;
        watchdog.disarm();
        if (generation != null) {
            generation.cancel();
            generation = null;
        }
        dispatch(new ToolLoopEvent.Cancel());
        emit(new TimelineEvent.TurnFinished(FinishReason.CANCELLED));
    }

    @Override public boolean isCancelled() {
        return cancelled;
    }

    /** Emits one timeline event when a consumer is registered. */
    private void emit(TimelineEvent event) {
        if (listener != null) {
            listener.accept(event);
        }
    }

    private void dispatch(ToolLoopEvent event) {
        lastEvent = event.getClass().getSimpleName();
        scheduler.main(() -> {
            NextAction action = decider.decide(observable.value(), event);
            observable.set(action.state);
            watchdog.touch();
            for (NextAction.Effect effect : action.effects) effects(effect, action.state);
        });
    }

    private void effects(NextAction.Effect effect, ToolLoopState state) {
        if (effect instanceof NextAction.CallModel) {
            callModel();
        } else if (effect instanceof NextAction.RequestConfirmation) {
            emit(new TimelineEvent.ConfirmationRequired(state.pending));
        } else if (effect instanceof NextAction.ExecuteTools) {
            executeBatch(state.pending);
        } else if (effect instanceof NextAction.NotifyFinished) {
            watchdog.disarm();
            emit(new TimelineEvent.TurnFinished(state.finishReason));
        } else if (effect instanceof NextAction.NotifyFailed) {
            watchdog.disarm();
            emit(new TimelineEvent.TurnFailed(
                    ((NextAction.NotifyFailed) effect).error));
        } else if (effect instanceof NextAction.NotifyBudgetExceeded) {
            watchdog.disarm();
            NextAction.NotifyBudgetExceeded budget = (NextAction.NotifyBudgetExceeded) effect;
            emit(new TimelineEvent.BudgetExceeded(budget.requested, budget.used, budget.max));
        }
    }

    private void callModel() {
        callModel(0);
    }

    private void callModel(int attempt) {
        if (cancelled) return;
        try {
            streamAttempt(attempt);
        } catch (RuntimeException error) {
            // A request that cannot even be built must fail the turn instead of leaving the
            // loop waiting for a response that was never requested.
            dispatch(new ToolLoopEvent.Failed(new DomainException(ErrorCode.UNKNOWN,
                    "model request failed: " + error)));
        }
    }

    /** Builds the request for one attempt and hands it to the transport. */
    private void streamAttempt(int attempt) {
        merger.clear();
        text = new StringBuilder();
        reasoningText.setLength(0);
        if (attempt == 0) {
            emit(new TimelineEvent.TurnStarted());
        }
        ChatRequest request = ChatRequest.builder()
                .model(model.modelId)
                .conversation(conversationId)
                .system(systemPrompt)
                .messages(history)
                // Models without native tool support must not receive a tools field at all;
                // their tool awareness comes from the prompt fallback built by the caller.
                .tools(model.supportsTools ? schemas()
                        : java.util.Collections.<ToolSchema>emptyList())
                .sampling(model.temperature, model.maxTokens)
                .reasoning(reasoning)
                .stream(true)
                .build();
        requestStartedNanos = System.nanoTime();
        firstDeltaNanos = 0L;
        promptTokens = 0;
        completionTokens = 0;
        cachedTokens = 0;
        generation = client.stream(model, request, new ModelClient.Listener() {
            @Override public void onEvent(StreamEvent event) {
                if (event.text.length() > 0) {
                    markFirstDelta();
                    text.append(event.text);
                    emit(new TimelineEvent.TextDelta(event.text));
                }
                if (event.reasoning.length() > 0) {
                    markFirstDelta();
                    reasoningText.append(event.reasoning);
                    emit(new TimelineEvent.ReasoningDelta(event.reasoning));
                }
                // Usage arrives in a separate event (Anthropic) or on the last one (OpenAI);
                // the largest positive report wins so two-phase accounting stays correct.
                promptTokens = Math.max(promptTokens, event.promptTokens);
                completionTokens = Math.max(completionTokens, event.completionTokens);
                cachedTokens = Math.max(cachedTokens, event.cachedTokens);
                for (ToolCallDraft draft : event.calls) {
                    merger.accept(draft.index, draft.id, draft.name, draft.arguments);
                }
            }

            @Override public void onComplete() {
                scheduler.io(() -> onResponse());
            }

            @Override public void onError(DomainException error) {
                if (cancelled) return;
                int next = attempt + 1;
                // A rejected credential or an unusable endpoint fails identically every time;
                // repeating it only delays the message the user needs. The failure is forwarded
                // with its own code so the UI and the error log keep the classification.
                if (!retryable(error.code()) || next >= MAX_ATTEMPTS) {
                    dispatch(new ToolLoopEvent.Failed(error));
                    return;
                }
                emit(new TimelineEvent.Retry(next, MAX_ATTEMPTS, error));
                scheduler.io(RETRY_DELAY_MS, () -> callModel(next));
            }
        });
    }

    /** Records the time of the first streamed content delta of the current attempt. */
    private void markFirstDelta() {
        if (firstDeltaNanos == 0L) {
            firstDeltaNanos = System.nanoTime();
        }
    }

    /**
     * Reports whether the same request is worth repeating after this failure.
     *
     * <p>Only transport-level codes are transient. Configuration and credential failures
     * ({@code INVALID_INPUT}, {@code AUTH}, {@code NOT_FOUND}), a missing prompt and a
     * cancellation produce the same outcome on every attempt, so repeating them just delays the
     * error report.</p>
     *
     * @param code classification reported by the model client
     * @return true for failures that a later identical request may overcome
     */
    private static boolean retryable(ErrorCode code) {
        return code == ErrorCode.NETWORK || code == ErrorCode.TIMEOUT
                || code == ErrorCode.RATE_LIMIT || code == ErrorCode.UNKNOWN;
    }

    private void onResponse() {
        if (cancelled) return;
        generation = null;
        try {
            buildResponse();
        } catch (RuntimeException error) {
            dispatch(new ToolLoopEvent.Failed(new DomainException(ErrorCode.UNKNOWN,
                    "loop response handling failed: " + error)));
        }
    }

    /** Builds the assistant row of one finished attempt and dispatches its next hop. */
    private void buildResponse() {
        long completedNanos = System.nanoTime();
        long ttftMs = firstDeltaNanos == 0L ? 0L
                : Math.max(0L, (firstDeltaNanos - requestStartedNanos) / 1_000_000L);
        long durationMs = Math.max(0L, (completedNanos - requestStartedNanos) / 1_000_000L);
        List<ToolCall> calls = new ArrayList<>();
        List<ToolCallRecord> records = new ArrayList<>();
        for (ToolCallDraft draft : merger.completed()) {
            String id = draft.id.isEmpty() ? Ids.prefixed("call") : draft.id;
            calls.add(new ToolCall(id, draft.name, draft.arguments));
            records.add(new ToolCallRecord(id, draft.name, draft.arguments));
        }
        Message.Builder assistantBuilder = Message.builder()
                .id(Ids.prefixed("msg"))
                .role(Role.ASSISTANT)
                .status(Message.Status.COMPLETE);
        // Providers that replay reasoning need this turn's assistant row to serialize exactly like
        // the persisted row the next turn reloads from the database, or the replayed prefix stops
        // matching byte-for-byte at the first assistant message.
        if (reasoning != null && reasoning.replayReasoning && reasoningText.length() > 0) {
            assistantBuilder.addBlock(ContentBlock.reasoning(reasoningText.toString()));
        }
        Message assistant = assistantBuilder
                .addBlock(ContentBlock.text(text.toString()))
                .toolCalls(records)
                .tokens(promptTokens, completionTokens, cachedTokens)
                .timing(ttftMs, durationMs)
                .build();
        if (!records.isEmpty()) {
            history.add(assistant);
        }
        final Message delivered = assistant;
        scheduler.main(() -> emit(new TimelineEvent.AssistantCompleted(delivered)));
        if (calls.isEmpty() && injectNotices()) {
            // A background task finished unnoticed: keep the turn alive with a hidden user
            // message instead of ending it, so the model can read the output and continue.
            dispatch(new ToolLoopEvent.ToolsFinished());
            return;
        }
        dispatch(new ToolLoopEvent.ResponseReady(calls));
    }

    private void executeBatch(List<ToolCall> calls) {
        scheduler.io(() -> {
            try {
                for (ToolCall call : calls) {
                    if (cancelled) return;
                    runCall(call);
                }
                // The next tool call round is the moment the model learns about background
                // completions; the notice rides along with the tool results in the next request.
                injectNotices();
            } catch (RuntimeException error) {
                // A broken batch must never strand the turn: keep the call/result pairing valid,
                // report the failure and continue the chain so the model can recover.
                ensureToolResults(calls);
                emit(new TimelineEvent.LoopStalled("tool batch failed",
                        "tool batch failed: " + error + "\n" + diagnostics(0)));
            } finally {
                if (!cancelled) dispatch(new ToolLoopEvent.ToolsFinished());
            }
        });
    }

    /**
     * Appends a failure result for every call of the batch that has none.
     *
     * <p>Providers reject an assistant tool call without a matching result, so a batch that died
     * midway must still answer every call before the loop asks the model again.</p>
     */
    private void ensureToolResults(List<ToolCall> calls) {
        for (ToolCall call : calls) {
            if (hasToolResult(call.id)) continue;
            Message row = Message.builder()
                    .id(Ids.prefixed("msg"))
                    .role(Role.TOOL)
                    .tool(call.id, call.name)
                    .addBlock(ContentBlock.text(
                            "Tool result lost: the batch failed before this call finished."))
                    .build();
            history.add(row);
            emit(new TimelineEvent.ToolCompleted(row, call,
                    ToolResult.failure(call.id, "Tool result lost")));
        }
    }

    /** True when the history already holds the result of one call. */
    private boolean hasToolResult(String callId) {
        for (Message message : history) {
            if (message.role == Role.TOOL && callId.equals(message.toolCallId)) return true;
        }
        return false;
    }

    /** Executes one call and appends its result; an unexpected failure becomes a failed result. */
    private void runCall(ToolCall call) {
        ToolResult result;
        try {
            result = execute(call);
        } catch (RuntimeException error) {
            result = ToolResult.failure(call.id, "Tool execution failed: " + error);
        }
        Message.Builder toolMessage = Message.builder()
                .id(Ids.prefixed("msg"))
                .role(Role.TOOL)
                .tool(call.id, call.name)
                .addBlock(ContentBlock.text(result.content));
        if (!result.imagePath.isEmpty()) {
            toolMessage.addBlock(ContentBlock.image(result.imagePath));
        }
        final Message toolRow = toolMessage.build();
        final ToolResult outcome = result;
        history.add(toolRow);
        watchdog.touch();
        scheduler.main(() -> emit(new TimelineEvent.ToolCompleted(toolRow, call, outcome)));
    }

    /**
     * Appends one hidden USER message aggregating every runtime event that reached the loop
     * without the model observing it (shell completions, sub-agent results, routed replies).
     * Runs on the IO scheduler; returns true when injected.
     */
    private boolean injectNotices() {
        List<String> notices = collectInboxNotices();
        if (notices.isEmpty()) return false;
        StringBuilder body = new StringBuilder(
                "(runtime event notice - not from the user)\n");
        for (String notice : notices) {
            body.append("- ").append(notice).append('\n');
        }
        Message notice = Message.builder()
                .id(Ids.prefixed("msg"))
                .role(Role.USER)
                .visibility(Message.Visibility.HIDDEN)
                .status(Message.Status.COMPLETE)
                .addBlock(ContentBlock.text(body.toString()))
                .build();
        history.add(notice);
        final Message delivered = notice;
        scheduler.main(() -> emit(new TimelineEvent.NoticeInjected(delivered)));
        return true;
    }

    /**
     * Collects the notice texts of one destructive inbox drain. When a {@link RuntimeInbox}
     * is wired it is the only source; otherwise the legacy background-registry drain keeps
     * working unchanged.
     */
    private List<String> collectInboxNotices() {
        List<String> notices = new ArrayList<>();
        RuntimeInbox inbox = toolContext.inbox();
        if (inbox != null) {
            try {
                for (RuntimeEvent event : inbox.drain()) {
                    notices.add(event.noticeText());
                }
            } catch (Exception error) {
                // A failed poll keeps the loop running; the next injection point retries.
                System.err.println("runtime inbox poll failed: " + error);
            }
            return notices;
        }
        BackgroundTasks backgrounds = toolContext.backgrounds();
        if (backgrounds == null) return notices;
        try {
            notices.addAll(backgrounds.drainCompleted());
        } catch (Exception error) {
            // Same policy as the inbox path: a failed poll retries later.
            System.err.println("background notice poll failed: " + error);
        }
        return notices;
    }

    private ToolResult execute(ToolCall call) {
        Tool tool = tools.find(call.name);
        if (tool == null) return ToolResult.failure(call.id, "Unknown tool: " + call.name);
        if (gate != null) {
            String denied = gate.denyReason(tool);
            if (denied != null) return ToolResult.failure(call.id, denied);
        }
        if (tool.mutating() && !toolContext.mutationAllowed()) {
            return ToolResult.failure(call.id, "Tool requires confirmation: " + call.name);
        }
        try {
            // Lenient on purpose: models emit fenced, single-quoted or truncated argument JSON.
            if (tool.mutating() && !ToolJson.complete(call.arguments)) {
                return ToolResult.failure(call.id,
                        "Tool arguments were truncated: " + call.name);
            }
            return tool.execute(toolContext, ToolJson.object(call.arguments));
        } catch (Exception error) {
            return ToolResult.failure(call.id, error.getMessage() == null
                    ? error.getClass().getSimpleName() : error.getMessage());
        }
    }

    private List<ToolSchema> schemas() {
        List<ToolSchema> schemas = new ArrayList<>();
        // Every registered tool keeps its declaration: the catalog is identical on every request,
        // and mode differences are enforced per call by {@link ToolGate} instead.
        for (Tool tool : tools.all()) {
            schemas.add(new ToolSchema(tool.name(), tool.description(), tool.parametersJson()));
        }
        return schemas;
    }

    public List<Message> history() {
        return new ArrayList<>(history);
    }
}
