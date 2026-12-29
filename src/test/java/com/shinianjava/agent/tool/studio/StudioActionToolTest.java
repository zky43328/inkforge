package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 路线B 确认门：写操作只能“提议”绝不执行；非写动作照常经 handler 执行。 */
class StudioActionToolTest {

    @Test
    void writeConfirmToolProposesButNeverExecutes() {
        var calls = new AtomicInteger();
        var tool = new StudioActionTool(StudioAction.ADOPT_OUTLINE,
                (args, beforeCommit) -> { calls.incrementAndGet(); return new ToolExecutor.Result("OK", "{}"); });

        var result = tool.execute("{\"version\":2}");

        assertEquals("NEEDS_CONFIRMATION", result.status());
        assertTrue(result.content().contains("adopt_outline"), "待确认卡应带动作名");
        assertEquals(0, calls.get(), "未确认前写操作绝不得执行真实写入");
    }

    @Test
    void nonWriteToolExecutesThroughHandler() {
        var calls = new AtomicInteger();
        var tool = new StudioActionTool(StudioAction.GENERATE_CHAPTER,
                (args, beforeCommit) -> { calls.incrementAndGet(); return new ToolExecutor.Result("OK", "{\"status\":\"OK\"}"); });

        assertEquals("OK", tool.execute("{\"chapterNo\":2}").status());
        assertEquals(1, calls.get());
    }

    @Test
    void beforeCommitIsPassedThroughToHandler() {
        var seen = new AtomicInteger();
        Runnable before = seen::incrementAndGet;
        var tool = new StudioActionTool(StudioAction.SELECT_PLATFORM,
                (args, beforeCommit) -> { beforeCommit.run(); return new ToolExecutor.Result("OK", "{}"); });

        tool.execute("{\"platform\":\"知乎\"}", before);

        assertEquals(1, seen.get(), "beforeCommit 应透传给真实 handler");
    }

    @Test
    void definitionCarriesNameAndStrictSchema() {
        var tool = new StudioActionTool(StudioAction.ADOPT_CHAPTER,
                (args, beforeCommit) -> new ToolExecutor.Result("OK", "{}"));
        assertEquals("adopt_chapter", tool.definition().name());
        assertTrue(tool.definition().parametersJson().contains("additionalProperties"));
    }

    @Test
    void modelMayExecuteDirectlyOnlyForNonWrite() {
        assertTrue(StudioAction.READ_MEMORY.modelMayExecuteDirectly());
        assertTrue(StudioAction.GENERATE_CHAPTER.modelMayExecuteDirectly());
        assertTrue(StudioAction.SELECT_PLATFORM.modelMayExecuteDirectly());
        assertFalse(StudioAction.ADOPT_OUTLINE.modelMayExecuteDirectly());
        assertFalse(StudioAction.ADOPT_CHAPTER.modelMayExecuteDirectly());
        assertFalse(StudioAction.PROPOSE_MEMORY_CORRECTION.modelMayExecuteDirectly());
    }
}
