package cn.lineai.feature.chat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.lineai.core.model.ContentBlock;
import cn.lineai.core.model.Message;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.core.model.Role;
import cn.lineai.data.api.SettingsStore;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ContextCompactorTest {

    private ModelConfig model(boolean enabled) {
        return ModelConfig.builder().identity("m", "M")
                .endpoint("p", "model", "https://example.com/v1")
                .context(20_000, 4096)
                .compression(enabled, true, "")
                .build();
    }

    private final Map<String, String> values = new HashMap<>();

    private SettingsStore settings() {
        return new SettingsStore() {
            public String get(String key, String fallback) {
                return values.containsKey(key) ? values.get(key) : fallback;
            }
            public int getInt(String key, int fallback) {
                String value = values.get(key);
                if (value == null) return fallback;
                try {
                    return Integer.parseInt(value);
                } catch (NumberFormatException error) {
                    return fallback;
                }
            }
            public void put(String key, String value) { values.put(key, value); }
            public void remove(String key) { values.remove(key); }
            public void invalidate() { }
            public Map<String, String> all() { return values; }
        };
    }

    private List<Message> messages(int count, int chars) {
        List<Message> list = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < chars; i++) text.append('x');
        for (int i = 0; i < count; i++) {
            list.add(Message.builder().id("m" + i).conversationId("c").seq(i + 1)
                    .role(i % 2 == 0 ? Role.USER : Role.ASSISTANT)
                    .addBlock(ContentBlock.text(i + ":" + text))
                    .build());
        }
        return list;
    }

    @Test public void compressesOldRangeOnceAndKeepsAStableBoundary() {
        final List<String> prompts = new ArrayList<>();
        ContextCompactor.Result first = ContextCompactor.prepare(model(true), null, settings(),
                "c", messages(20, 4000), true, "Summarize.", (model, prompt) -> {
                    prompts.add(prompt);
                    return "SUMMARY";
                });
        assertEquals("SUMMARY", first.summary);
        assertEquals("SUMMARY", first.history.get(0).plainText());
        assertTrue(first.history.size() < 20);
        int boundary = Integer.parseInt(values.get(ContextCompactor.boundaryKey("c")));
        assertTrue(boundary > 0);
        assertEquals(1, prompts.size());
        assertTrue(prompts.get(0).contains("[user] 0:"));
    }

    @Test public void unchangedHistoryIsNotSummarizedAgain() {
        final List<String> prompts = new ArrayList<>();
        List<Message> loaded = messages(20, 4000);
        ContextCompactor.prepare(model(true), null, settings(), "c", loaded, true, "Summarize.",
                (model, prompt) -> {
                    prompts.add(prompt);
                    return "SUMMARY";
                });
        ContextCompactor.Result again = ContextCompactor.prepare(model(true), null, settings(),
                "c", loaded, true, "Summarize.", (model, prompt) -> {
                    prompts.add(prompt);
                    return "SECOND";
                });
        assertEquals(1, prompts.size());
        assertEquals("SUMMARY", again.summary);
        assertEquals("SUMMARY", again.history.get(0).plainText());
    }

    @Test public void appendedMessagesAreAppendedAfterTheSummary() {
        final List<String> prompts = new ArrayList<>();
        List<Message> loaded = messages(20, 4000);
        ContextCompactor.Result first = ContextCompactor.prepare(model(true), null, settings(),
                "c", loaded, true, "Summarize.", (model, prompt) -> {
                    prompts.add(prompt);
                    return "SUMMARY";
                });
        loaded.add(Message.builder().id("m20").conversationId("c").seq(21).role(Role.USER)
                .addBlock(ContentBlock.text("next question")).build());
        ContextCompactor.Result next = ContextCompactor.prepare(model(true), null, settings(),
                "c", loaded, true, "Summarize.", (model, prompt) -> {
                    prompts.add(prompt);
                    return "SECOND";
                });
        assertEquals(1, prompts.size());
        assertEquals(first.history.size() + 1, next.history.size());
        assertEquals("SUMMARY", next.history.get(0).plainText());
        assertEquals("next question", next.history.get(next.history.size() - 1).plainText());
    }

    @Test public void disabledCompressionKeepsEverything() {
        ContextCompactor.Result result = ContextCompactor.prepare(model(false), null, settings(),
                "c", messages(20, 4000), true, "Summarize.", (model, prompt) -> "SUMMARY");
        assertEquals("", result.summary);
        assertEquals(20, result.history.size());
        assertTrue(values.isEmpty());
    }

    @Test public void compressorFailureFallsBackToFullHistory() {
        ContextCompactor.Result result = ContextCompactor.prepare(model(true), null, settings(),
                "c", messages(20, 4000), true, "Summarize.", (model, prompt) -> {
                    throw new IllegalStateException("offline");
                });
        assertEquals("", result.summary);
        assertEquals(20, result.history.size());
        assertFalse(values.containsKey(ContextCompactor.boundaryKey("c")));
    }

    @Test public void retainedTailNeverOpensOnAToolRow() {
        List<Message> loaded = new ArrayList<>(messages(17, 4000));
        loaded.add(Message.builder().id("a17").conversationId("c").seq(18).role(Role.ASSISTANT)
                .addBlock(ContentBlock.text("assistant call")).build());
        loaded.add(Message.builder().id("t18").conversationId("c").seq(19).role(Role.TOOL)
                .addBlock(ContentBlock.text("tool output")).build());
        loaded.add(Message.builder().id("t19").conversationId("c").seq(20).role(Role.TOOL)
                .addBlock(ContentBlock.text("tool output 2")).build());
        ContextCompactor.Result result = ContextCompactor.prepare(model(true), null, settings(),
                "c", loaded, true, "Summarize.", (model, prompt) -> "SUMMARY");
        assertTrue(result.history.size() > 1);
        assertFalse(result.history.get(1).role == Role.TOOL);
    }

    @Test public void manualCompactionIgnoresAutomaticThresholds() throws Exception {
        assertTrue(ContextCompactor.compactNow(model(false), null, settings(), "c",
                messages(20, 4000), "Summarize.", (compressor, prompt) -> "MANUAL"));
        assertEquals("MANUAL", values.get(ContextCompactor.key("c")));
        assertTrue(Integer.parseInt(values.get(ContextCompactor.boundaryKey("c"))) > 0);
    }

    @Test public void manualCompactionSkipsConversationsWithoutAUsefulRange() throws Exception {
        assertFalse(ContextCompactor.compactNow(model(false), null, settings(), "c",
                messages(2, 100), "Summarize.", (compressor, prompt) -> "MANUAL"));
    }
}
