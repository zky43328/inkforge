package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.toolcalling.ToolCall;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.llm.toolcalling.ToolModelCompletion;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** 路线B：动作工具接入现有 ToolLoop 的行为验证（用脚本化 fake 模型，不接真实域服务）。 */
class StudioActionLoopTest {
    private final ToolLoop.Limits limits = new ToolLoop.Limits(4, 4, 2, 2048, 90000, 4096);
    private final List<List<com.shinianjava.llm.toolcalling.ToolDefinition>> offered = new ArrayList<>();
    private int seq;

    private ToolLoop loop(ToolModelCompletion... replies) {
        var queue = new ArrayDeque<>(List.of(replies));
        return new ToolLoop((prompt, messages, tools, budget, timeout) -> {
            offered.add(List.copyOf(tools));
            return queue.removeFirst();
        }, limits, () -> 0L);
    }

    private ToolLoop.Task task() {
        return new ToolLoop.Task("run", "w", "c", "帮我续写", "你是助手",
                List.of(ToolMessage.user("帮我续写")), null, "studio-action", "v1", "tool-v1", Map.of());
    }

    private ToolModelCompletion call(String name, String args) {
        return new ToolModelCompletion(ToolMessage.assistant(null,
                List.of(new ToolCall("call-" + (seq++), "function", name, args))), "tool_calls");
    }

    private ToolModelCompletion answer() {
        return new ToolModelCompletion(ToolMessage.assistant("已完成"), "stop");
    }

    @Test
    void canGenerateDraftsAcrossMultipleStepsThenAnswer() {
        var gen = new AtomicInteger();
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        handlers.put(StudioAction.GENERATE_CHAPTER,
                (args, bc) -> { gen.incrementAndGet(); return new ToolExecutor.Result("OK", "{\"status\":\"OK\"}"); });

        var allowed = StudioActionTools.executors("CONTINUE_CHAPTER", handlers);
        var result = loop(call("generate_chapter", "{\"chapterNo\":1}"),
                call("generate_chapter", "{\"chapterNo\":2}"), answer()).run(task(), allowed, () -> {});

        assertEquals(2, gen.get(), "应连续生成两章待审稿");
        assertEquals("已完成", result.text());
    }

    @Test
    void writeActionOnlyProposesAndNeverExecutes() {
        var adopt = new AtomicInteger();
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        handlers.put(StudioAction.ADOPT_OUTLINE,
                (args, bc) -> { adopt.incrementAndGet(); return new ToolExecutor.Result("OK", "{}"); });

        var allowed = StudioActionTools.executors("REVIEW_OUTLINE", handlers);
        var result = loop(call("adopt_outline", "{\"version\":1}"), answer()).run(task(), allowed, () -> {});

        assertEquals(0, adopt.get(), "写操作未确认前绝不能被真实执行");
        assertEquals("已完成", result.text());
    }

    @Test
    void toolOutsideStageWhitelistIsRejectedAndNeverRuns() {
        var gen = new AtomicInteger();
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        handlers.put(StudioAction.GENERATE_CHAPTER,
                (args, bc) -> { gen.incrementAndGet(); return new ToolExecutor.Result("OK", "{}"); });

        // REVIEW_OUTLINE 白名单不含 generate_chapter，因此该动作即便被模型选中也不会进入 loop
        var allowed = StudioActionTools.executors("REVIEW_OUTLINE", handlers);
        loop(call("generate_chapter", "{\"chapterNo\":1}"), answer()).run(task(), allowed, () -> {});

        assertEquals(0, gen.get(), "阶段白名单外的动作不应被执行");
    }

    @Test
    void offeredToolsEqualStageWhitelist() {
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        for (var action : StudioAction.values())
            handlers.put(action, (args, bc) -> new ToolExecutor.Result("OK", "{}"));

        var allowed = StudioActionTools.executors("CONTINUE_CHAPTER", handlers);
        var expected = StudioActionRegistry.legalFor("CONTINUE_CHAPTER").stream()
                .map(StudioAction::toolName).collect(Collectors.toSet());

        assertEquals(expected, new HashSet<>(allowed.keySet()), "loop 暴露的工具应等于阶段白名单");
    }

    @Test
    void unknownStageOffersOnlyReadTools() {
        var handlers = new HashMap<StudioAction, StudioActionTool.Handler>();
        for (var action : StudioAction.values())
            handlers.put(action, (args, bc) -> new ToolExecutor.Result("OK", "{}"));

        var allowed = StudioActionTools.executors("DISCUSS_IDEA", handlers);
        assertTrue(allowed.keySet().stream()
                        .allMatch(n -> StudioActionRegistry.byName(n).orElseThrow().effect() == StudioAction.Effect.READ),
                "讨论/未知阶段只应暴露只读工具");
    }
}
