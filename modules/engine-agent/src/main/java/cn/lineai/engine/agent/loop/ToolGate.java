package cn.lineai.engine.agent.loop;

import cn.lineai.tool.api.Tool;

/**
 * Per-turn admission check applied to every tool call before execution.
 *
 * <p>The tool catalog offered to the model is deliberately constant so the request prefix stays
 * cacheable; switching a session mode therefore cannot remove a declaration from the request.
 * Instead the loop consults this gate, which returns a model-facing refusal for calls the current
 * mode forbids. A refused call still produces a normal TOOL result, so the turn continues and the
 * model can correct itself without losing the conversation prefix.</p>
 */
public interface ToolGate {

    /**
     * Decides whether one call may run.
     *
     * @param tool the declared tool the model is calling
     * @return {@code null} when the call may run, otherwise the refusal text reported to the model
     */
    String denyReason(Tool tool);
}
