package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 路线B 确认闭环：登记不执行、确认才执行、取消/不存在不执行、仅写动作可登记。 */
class StudioActionConfirmationServiceTest {

    private final AtomicInteger adoptCalls = new AtomicInteger();
    private StudioActionConfirmationService service() {
        Map<StudioAction, StudioActionTool.Handler> handlers = new HashMap<>();
        handlers.put(StudioAction.ADOPT_CHAPTER,
                (args, bc) -> { adoptCalls.incrementAndGet(); return new ToolExecutor.Result("OK", "{\"status\":\"OK\"}"); });
        return new StudioActionConfirmationService(handlers);
    }

    @Test
    void proposeDoesNotExecute() {
        var svc = service();
        var p = svc.propose(StudioAction.ADOPT_CHAPTER, "第1章第2版", "采用这版");
        assertEquals("adopt_chapter", p.actionName());
        assertEquals(1, svc.list().size());
        assertEquals(0, adoptCalls.get(), "登记待确认阶段绝不能执行写操作");
    }

    @Test
    void confirmExecutesOnceThenNotFound() {
        var svc = service();
        var p = svc.propose(StudioAction.ADOPT_CHAPTER, "第1章第2版", "采用这版");
        assertEquals("OK", svc.confirm(p.id(), "{}", () -> {}).status());
        assertEquals(1, adoptCalls.get());
        assertEquals("NOT_FOUND", svc.confirm(p.id(), "{}", () -> {}).status(), "重复确认应失效");
        assertEquals(1, adoptCalls.get());
    }

    @Test
    void cancelPreventsExecution() {
        var svc = service();
        var p = svc.propose(StudioAction.ADOPT_CHAPTER, "第1章第2版", "采用这版");
        assertTrue(svc.cancel(p.id()));
        assertEquals("NOT_FOUND", svc.confirm(p.id(), "{}", () -> {}).status());
        assertEquals(0, adoptCalls.get());
    }

    @Test
    void onlyWriteActionsCanBeProposed() {
        var svc = service();
        assertThrows(IllegalArgumentException.class,
                () -> svc.propose(StudioAction.GENERATE_CHAPTER, "生成", "写第2章"));
    }

    @Test
    void confirmWithoutBoundHandlerIsUnsupported() {
        var svc = new StudioActionConfirmationService(Map.of());
        var p = svc.propose(StudioAction.ADOPT_OUTLINE, "大纲v1", "采用");
        assertEquals("UNSUPPORTED", svc.confirm(p.id(), "{}", () -> {}).status());
    }
}
