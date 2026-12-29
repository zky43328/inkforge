package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.toolcalling.ToolCall;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.llm.toolcalling.ToolModelCompletion;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 路线B 执行核：汇总“生成了什么 / 是否需作者确认 / 回复”，且写操作绝不执行。 */
class StudioActionLoopRunnerTest {
    private final ToolLoop.Limits limits = new ToolLoop.Limits(4, 4, 2, 2048, 90000, 4096);
    private int seq;

    private ToolModelCompletion call(String name, String args) {
        return new ToolModelCompletion(ToolMessage.assistant(null,
                List.of(new ToolCall("c" + (seq++), "function", name, args))), "tool_calls");
    }

    private ToolModelCompletion answer() {
        return new ToolModelCompletion(ToolMessage.assistant("已完成"), "stop");
    }

    private StudioActionLoopRunner runner(ToolModelCompletion... replies) {
        var queue = new ArrayDeque<>(List.of(replies));
        return new StudioActionLoopRunner((p, m, t, b, timeout) -> queue.removeFirst(), limits, () -> 0L);
    }

    private ToolLoop.Task task() {
        return new ToolLoop.Task("run", "w", "c", "帮我续写", "你是助手",
                List.of(ToolMessage.user("帮我续写")), null, "studio-action", "v1", "tool-v1", Map.of());
    }

    @Test
    void reportsExecutedDraftsAndNoConfirmation() {
        var gen = new AtomicInteger();
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        handlers.put(StudioAction.GENERATE_CHAPTER,
                (args, bc) -> { gen.incrementAndGet(); return new ToolExecutor.Result("OK", "{\"status\":\"OK\"}"); });

        var outcome = runner(call("generate_chapter", "{\"chapterNo\":1}"), answer())
                .run("CONTINUE_CHAPTER", task(), handlers, () -> {});

        assertFalse(outcome.needsConfirmation());
        assertTrue(outcome.executed().contains("generate_chapter"));
        assertEquals(1, gen.get());
        assertEquals("已完成", outcome.text());
    }

    @Test
    void surfacesConfirmationForWriteWithoutExecuting() {
        var adopt = new AtomicInteger();
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        handlers.put(StudioAction.ADOPT_OUTLINE,
                (args, bc) -> { adopt.incrementAndGet(); return new ToolExecutor.Result("OK", "{}"); });

        var outcome = runner(call("adopt_outline", "{\"version\":1}"), answer())
                .run("REVIEW_OUTLINE", task(), handlers, () -> {});

        assertTrue(outcome.needsConfirmation());
        assertEquals("adopt_outline", outcome.confirmAction());
        assertEquals(0, adopt.get(), "写操作未确认前不得执行");
        assertFalse(outcome.executed().contains("adopt_outline"));
    }
}
