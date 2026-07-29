package com.mewcode.compact;

import com.mewcode.llm.LlmClient;
import com.mewcode.llm.PromptTooLongException;
import com.mewcode.llm.Request;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.Usage;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

/** 脚本化 LlmClient：按调用序号回放事件帧，供 compact 包测试驱动摘要请求。 */
final class FakeCompactClient implements LlmClient {

    final AtomicInteger calls = new AtomicInteger();
    final List<Request> requests = new CopyOnWriteArrayList<>();
    private final IntFunction<List<StreamEvent>> script;

    FakeCompactClient(IntFunction<List<StreamEvent>> script) {
        this.script = script;
    }

    static List<StreamEvent> summaryOk(String summaryBody) {
        return List.of(
                new StreamEvent.TextDelta("<analysis>分析草稿，应被丢弃</analysis>\n<summary>\n"
                        + summaryBody + "\n</summary>"),
                new StreamEvent.UsageEvent(new Usage(100, 50)),
                new StreamEvent.StreamEnd("stop", 0, 0));
    }

    static List<StreamEvent> ptl() {
        return List.of(new StreamEvent.Error("prompt too long",
                new PromptTooLongException("prompt too long")));
    }

    static List<StreamEvent> ioError(String message) {
        return List.of(new StreamEvent.Error(message));
    }

    @Override
    public BlockingQueue<StreamEvent> stream(Request request) {
        int n = calls.incrementAndGet();
        requests.add(request);
        BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
        queue.addAll(script.apply(n));
        return queue;
    }

    @Override
    public String model() {
        return "fake-compact";
    }
}
