package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.toolcalling.ToolCallingModel;
import com.shinianjava.runtime.tool.ToolRunTrace;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * 路线B 执行核：按阶段白名单把动作工具挂到现有 ToolLoop 跑一轮，
 * 汇总“实际执行了哪些动作 / 是否有需作者确认的写操作提议 / 最终回复”。
 * 本身不含业务副作用——副作用全在各 ToolExecutor.Handler 内部，且写操作只会返回“待确认”。
 */
public final class StudioActionLoopRunner {
    /** needsConfirmation=true 时 confirmAction 为被提议（未执行）的写动作名。 */
    public record Outcome(String text, boolean needsConfirmation, String confirmAction,
                          List<String> executed, ToolRunTrace trace) {}

    private final ToolCallingModel model;
    private final ToolLoop.Limits limits;
    private final LongSupplier clock;

    public StudioActionLoopRunner(ToolCallingModel model, ToolLoop.Limits limits, LongSupplier clock) {
        this.model = Objects.requireNonNull(model);
        this.limits = Objects.requireNonNull(limits);
        this.clock = Objects.requireNonNull(clock);
    }

    public Outcome run(String stage, ToolLoop.Task task,
                       Map<StudioAction, StudioActionTool.Handler> handlers, Runnable basisCheck) {
        var loop = new ToolLoop(model, limits, clock);
        var allowed = StudioActionTools.executors(stage, handlers);
        var result = loop.run(task, allowed, basisCheck);
        String confirmAction = null;
        var executed = new ArrayList<String>();
        for (var step : result.trace().steps()) {
            if (StudioActionTool.NEEDS_CONFIRMATION.equals(step.status())) confirmAction = step.toolName();
            else if ("OK".equals(step.status())) executed.add(step.toolName());
        }
        return new Outcome(result.text(), confirmAction != null, confirmAction, List.copyOf(executed), result.trace());
    }
}
