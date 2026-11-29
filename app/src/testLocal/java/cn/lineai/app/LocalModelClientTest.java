package cn.lineai.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import cn.lineai.core.kernel.error.DomainException;
import cn.lineai.core.kernel.error.ErrorCode;
import cn.lineai.core.kernel.time.Cancellable;
import cn.lineai.core.kernel.time.Scheduler;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.runtime.LocalModelClient;
import cn.lineai.engine.ai.ModelClient;
import cn.lineai.engine.protocol.ChatRequest;
import cn.lineai.engine.protocol.StreamEvent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LocalModelClientTest {

    private ModelConfig model(ModelConfig.Protocol protocol, String path) {
        return ModelConfig.builder().identity("m", "M")
                .endpoint("local", "model", path.isEmpty() ? "" : "file")
                .protocol(protocol).local(path, "automatic").build();
    }

    @Test public void delegatesNonLocalAndMissingFilesToHttpClient() {
        AtomicInteger calls = new AtomicInteger();
        ModelClient fallback = (model, request, listener) -> {
            calls.incrementAndGet();
            return Cancellable.NONE;
        };
        LocalModelClient client = new LocalModelClient(fallback, Scheduler.immediate());
        ChatRequest request = ChatRequest.builder().model("m").build();
        client.stream(model(ModelConfig.Protocol.OPENAI_COMPATIBLE, ""), request,
                new NoopListener());
        client.stream(model(ModelConfig.Protocol.LOCAL_GGUF, ""), request, new NoopListener());
        assertEquals(2, calls.get());
    }

    @Test public void reportsUnavailableNativeBackendOnEveryAttempt() {
        AtomicInteger fallbackCalls = new AtomicInteger();
        ModelClient fallback = (model, request, listener) -> {
            fallbackCalls.incrementAndGet();
            return Cancellable.NONE;
        };
        LocalModelClient client = new LocalModelClient(fallback, Scheduler.immediate());
        final List<DomainException> failures = new ArrayList<>();
        ModelClient.Listener listener = new ModelClient.Listener() {
            public void onEvent(StreamEvent event) { }
            public void onComplete() { }
            public void onError(DomainException error) { failures.add(error); }
        };
        ChatRequest request = ChatRequest.builder().model("m").build();
        ModelConfig local = model(ModelConfig.Protocol.LOCAL_GGUF,
                "/data/user/0/cn.lineai/files/models/model.gguf");
        client.stream(local, request, listener);
        client.stream(local, request, listener);
        assertEquals(0, fallbackCalls.get());
        assertEquals(2, failures.size());
        for (DomainException failure : failures) {
            assertEquals(ErrorCode.UNKNOWN, failure.code());
            assertTrue(failure.detail().contains("local model backend unavailable"));
        }
    }

    private static final class NoopListener implements ModelClient.Listener {
        public void onEvent(cn.lineai.engine.protocol.StreamEvent event) { }
        public void onComplete() { }
        public void onError(cn.lineai.core.kernel.error.DomainException error) { }
    }
}
