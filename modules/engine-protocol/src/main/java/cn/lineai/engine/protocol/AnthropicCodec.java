package cn.lineai.engine.protocol;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

import cn.lineai.core.model.Message;
import cn.lineai.core.model.ModelProfile;
import cn.lineai.core.model.Role;

/**
 * Anthropic Messages API: streaming request body and SSE event parsing.
 *
 * <p>The Messages API requires strictly alternating user and assistant turns, so the request
 * builder groups consecutive TOOL results into one user turn of {@code tool_result} blocks and
 * merges injected notices into the preceding user message.</p>
 */
public final class AnthropicCodec {

    private AnthropicCodec() {
    }

    /**
     * Builds the JSON body of a Messages API streaming request.
     *
     * <p>{@code max_tokens} is mandatory. Claude 5 models use the adaptive thinking shape with
     * {@code output_config.effort} and a floor of 4096 output tokens; the Anthropic 4 and earlier
     * families keep the legacy enabled block with an explicit {@code budget_tokens}. Images are
     * sent as Base64 source blocks rather than data URLs.</p>
     *
     * @param request normalized completion request
     * @return the request body as JSON text
     * @throws IllegalStateException when the body cannot be serialized
     */
    public static String requestBody(ChatRequest request) {
        try {
            JSONObject body = new JSONObject();
            body.put("model", request.modelId);
            ReasoningSpec reasoning = request.reasoning;
            boolean adaptive = claudeAtLeastFive(request.modelId);
            boolean thinking = reasoning != null && reasoning.enabled();
            int budget = reasoning == null ? 0 : reasoning.thinkingBudget();
            body.put("max_tokens", adaptive
                    ? Math.max(4096, request.maxTokens)
                    : thinking ? Math.max(4096, budget + 1024) : 4096);
            body.put("stream", true);
            // Prompt caching is opt-in on the Messages API: without an explicit ephemeral
            // breakpoint nothing is cached at all. The stable head of every request is the tool
            // block and the system prompt, so both get a breakpoint, and one more marks the end
            // of the replayed history so the next turn can reuse everything before it.
            if (!request.systemPrompt.isEmpty()) {
                body.put("system", new JSONArray().put(new JSONObject()
                        .put("type", "text")
                        .put("text", request.systemPrompt)
                        .put("cache_control", cacheControl())));
            }
            JSONArray messages = messages(request);
            markLastMessageCache(messages);
            body.put("messages", messages);
            if (!request.tools.isEmpty()) {
                JSONArray tools = new JSONArray();
                for (ToolSchema tool : request.tools) {
                    tools.put(new JSONObject()
                            .put("name", tool.name)
                            .put("description", tool.description)
                            .put("input_schema", new JSONObject(tool.parametersJson)));
                }
                tools.getJSONObject(tools.length() - 1).put("cache_control", cacheControl());
                body.put("tools", tools);
            }
            applyReasoning(body, request.modelId, reasoning, adaptive, thinking);
            return body.toString();
        } catch (JSONException error) {
            throw new IllegalStateException("Cannot build Anthropic request", error);
        }
    }

    /** One ephemeral cache breakpoint; a fresh object per marker keeps the body immutable. */
    private static JSONObject cacheControl() {
        return new JSONObject().put("type", "ephemeral");
    }

    /**
     * Marks the trailing content block of the replayed history as a cache breakpoint.
     *
     * <p>The next turn replays the same history and only appends after it, so everything up to
     * this marker is served from the provider cache. String content is expanded into a text
     * block because only block arrays accept {@code cache_control}.</p>
     */
    private static void markLastMessageCache(JSONArray messages) throws JSONException {
        if (messages.length() == 0) return;
        JSONObject last = messages.optJSONObject(messages.length() - 1);
        if (last == null) return;
        String role = last.optString("role");
        if (!"user".equals(role) && !"assistant".equals(role)) return;
        Object content = last.opt("content");
        if (content instanceof JSONArray) {
            JSONArray blocks = (JSONArray) content;
            if (blocks.length() == 0) return;
            JSONObject block = blocks.optJSONObject(blocks.length() - 1);
            if (block == null) return;
            String type = block.optString("type");
            if ("text".equals(type) || "image".equals(type) || "tool_result".equals(type)) {
                block.put("cache_control", cacheControl());
            }
        } else if (content instanceof String && !((String) content).isEmpty()) {
            last.put("content", new JSONArray().put(new JSONObject()
                    .put("type", "text")
                    .put("text", content)
                    .put("cache_control", cacheControl())));
        }
    }

    /**
     * Writes the protocol-appropriate thinking block.
     *
     * <p>Claude 5 uses the adaptive shape plus an effort value; earlier families use the legacy
     * enabled block with a token budget. Disabling reasoning writes an explicit disabled block
     * where the family supports it and omits the block entirely for forced-thinking families,
     * whose API rejects a disable request.</p>
     */
    private static void applyReasoning(JSONObject body, String modelId, ReasoningSpec reasoning,
                                       boolean adaptive, boolean enabled) throws JSONException {
        if (reasoning == null) {
            return;
        }
        if (enabled) {
            if (adaptive) {
                body.put("thinking", new JSONObject()
                        .put("type", "adaptive")
                        .put("display", "summarized"));
                body.put("output_config", new JSONObject()
                        .put("effort", reasoning.wireValue()));
            } else {
                body.put("thinking", new JSONObject()
                        .put("type", "enabled")
                        .put("budget_tokens", reasoning.thinkingBudget()));
            }
            return;
        }
        if (ModelProfile.reasoningToggleable(modelId)) {
            body.put("thinking", new JSONObject().put("type", "disabled"));
        }
    }

    /** True for Claude 5 and later, determined from the model identifier. */
    private static boolean claudeAtLeastFive(String modelId) {
        String id = modelId == null ? "" : modelId.toLowerCase(Locale.ROOT);
        int start = id.indexOf("claude");
        if (start < 0) {
            return false;
        }
        int index = start + "claude".length();
        while (index < id.length() && !Character.isDigit(id.charAt(index))) {
            index++;
        }
        if (index >= id.length()) {
            return false;
        }
        int end = index;
        while (end < id.length() && Character.isDigit(id.charAt(end))) {
            end++;
        }
        try {
            return Integer.parseInt(id.substring(index, end)) >= 5;
        } catch (NumberFormatException error) {
            return false;
        }
    }

    /**
     * Encodes the conversation as Messages API turns.
     *
     * <p>Consecutive TOOL messages are grouped into a single user turn of {@code tool_result}
     * blocks; a text-only user message that would repeat the previous user role is merged into
     * that turn; assistant tool calls become {@code tool_use} blocks inside the assistant turn.</p>
     */
    private static JSONArray messages(ChatRequest request) throws JSONException {
        JSONArray messages = new JSONArray();
        int index = 0;
        while (index < request.messages.size()) {
            Message message = request.messages.get(index);
            if (message.role == Role.TOOL) {
                JSONArray content = new JSONArray();
                while (index < request.messages.size()
                        && request.messages.get(index).role == Role.TOOL) {
                    Message tool = request.messages.get(index);
                    content.put(new JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", tool.toolCallId)
                            .put("content", tool.plainText()));
                    index++;
                }
                messages.put(new JSONObject().put("role", "user").put("content", content));
                continue;
            }
            index++;
            String role = role(message.role);
            if (role == null) continue;
            String text = message.wireText();
            java.util.List<String> images = ImageData.paths(message);
            if (message.toolCalls.isEmpty()) {
                if (images.isEmpty()) {
                    if (text.isEmpty()) continue;
                    if (mergeIntoPreviousUser(messages, text)) continue;
                    messages.put(new JSONObject().put("role", role).put("content", text));
                } else {
                    JSONArray content = new JSONArray();
                    if (!text.isEmpty()) {
                        content.put(new JSONObject().put("type", "text").put("text", text));
                    }
                    for (String image : images) {
                        String data = ImageData.base64(image);
                        if (data.isEmpty()) {
                            // Keep one block per attachment: dropping it would silently rewrite
                            // an earlier message of the prefix when a file disappears.
                            content.put(new JSONObject().put("type", "text")
                                    .put("text", "[image unavailable]"));
                            continue;
                        }
                        content.put(new JSONObject().put("type", "image")
                                .put("source", new JSONObject()
                                        .put("type", "base64")
                                        .put("media_type", ImageData.mediaType(image))
                                        .put("data", data)));
                    }
                    messages.put(new JSONObject().put("role", role).put("content", content));
                }
            } else {
                JSONArray content = new JSONArray();
                if (!text.isEmpty()) content.put(new JSONObject().put("type", "text").put("text", text));
                for (cn.lineai.core.model.ToolCallRecord call : message.toolCalls) {
                    content.put(new JSONObject()
                            .put("type", "tool_use")
                            .put("id", call.id)
                            .put("name", call.name)
                            .put("input", new JSONObject(call.arguments)));
                }
                messages.put(new JSONObject().put("role", role).put("content", content));
            }
        }
        return messages;
    }

    /** Maps a role to the Messages API wire name; TOOL, SYSTEM and unknown roles yield null. */
    private static String role(Role role) {
        if (role == Role.USER) return "user";
        if (role == Role.ASSISTANT) return "assistant";
        return null;
    }

    /**
     * Appends {@code text} to the previous user message instead of emitting a second consecutive
     * user turn (injected notices follow tool-result user messages); returns true when merged.
     */
    private static boolean mergeIntoPreviousUser(JSONArray messages, String text)
            throws JSONException {
        if (messages.length() == 0) return false;
        JSONObject last = messages.optJSONObject(messages.length() - 1);
        if (last == null || !"user".equals(last.optString("role"))) return false;
        JSONArray content = last.optJSONArray("content");
        if (content == null) {
            content = new JSONArray();
            content.put(new JSONObject().put("type", "text")
                    .put("text", last.optString("content")));
        }
        content.put(new JSONObject().put("type", "text").put("text", text));
        last.put("content", content);
        return true;
    }

    /** Returns a stateless decoder over {@link #parse(String)}. */
    public static StreamDecoder decoder() {
        return AnthropicCodec::parse;
    }

    /**
     * Parses one Messages API SSE payload.
     *
     * @param payload data field of one SSE event
     * @return decoded event; an empty event for unrecognised event types
     * @throws IllegalStateException when the provider reports an {@code error} event or the
     *         payload is not valid JSON
     */
    public static StreamEvent parse(String payload) {
        try {
            JSONObject event = new JSONObject(payload);
            String type = event.optString("type");
            if ("error".equals(type)) {
                throw new IllegalStateException("Anthropic error: " + event.opt("error"));
            }
            if ("message_start".equals(type)) {
                JSONObject message = event.optJSONObject("message");
                JSONObject usage = message == null ? null : message.optJSONObject("usage");
                int input = 0;
                int cached = 0;
                if (usage != null) {
                    // cache_read and cache_creation are reported apart from input_tokens; the
                    // prompt size is their sum, and only cache_read is a cache hit.
                    int cacheRead = usage.optInt("cache_read_input_tokens", 0);
                    int cacheCreation = usage.optInt("cache_creation_input_tokens", 0);
                    input = usage.optInt("input_tokens", 0) + cacheRead + cacheCreation;
                    cached = cacheRead;
                }
                return StreamEvent.of("", "", "", input, 0, cached);
            }
            if ("message_delta".equals(type)) {
                JSONObject delta = event.optJSONObject("delta");
                JSONObject usage = event.optJSONObject("usage");
                return StreamEvent.of("", "", delta == null ? "" : delta.optString("stop_reason", ""),
                        0, usage == null ? 0 : usage.optInt("output_tokens", 0));
            }
            if ("content_block_start".equals(type)) {
                JSONObject block = event.optJSONObject("content_block");
                if (block != null && "redacted_thinking".equals(block.optString("type"))) {
                    return StreamEvent.reasoning("[redacted thinking]");
                }
                if (block != null && "tool_use".equals(block.optString("type"))) {
                    return StreamEvent.calls(java.util.Collections.singletonList(
                            new ToolCallDraft(event.optInt("index", 0), block.optString("id", ""),
                                    block.optString("name", ""), "")));
                }
                return StreamEvent.of("", "", "", 0, 0);
            }
            if ("content_block_delta".equals(type)) {
                JSONObject delta = event.optJSONObject("delta");
                if (delta == null) return StreamEvent.of("", "", "", 0, 0);
                String deltaType = delta.optString("type");
                if ("thinking_delta".equals(deltaType)) {
                    return StreamEvent.reasoning(delta.optString("thinking", ""));
                }
                if ("text_delta".equals(deltaType)) {
                    return StreamEvent.text(delta.optString("text", ""));
                }
                if ("input_json_delta".equals(deltaType)) {
                    return StreamEvent.calls(java.util.Collections.singletonList(
                            new ToolCallDraft(event.optInt("index", 0), "", "",
                                    delta.optString("partial_json", ""))));
                }
            }
            return StreamEvent.of("", "", "", 0, 0);
        } catch (JSONException error) {
            throw new IllegalStateException("Anthropic stream parse failed", error);
        }
    }

    /**
     * Normalises a base URL to the Messages endpoint.
     *
     * @param baseUrl provider base URL, with or without the {@code /v1} prefix
     * @return URL whose path ends with {@code /v1/messages}
     */
    public static String messagesEndpoint(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/messages")) return base;
        if (base.endsWith("/v1")) return base + "/messages";
        return base + "/v1/messages";
    }

    /**
     * Wraps one message in an immutable single-element list.
     *
     * @param message message to wrap
     * @return single-element list containing {@code message}
     */
    public static List<Message> asList(Message message) {
        return java.util.Collections.singletonList(message);
    }
}
