package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.llm.toolcalling.ToolDefinition;

import java.util.Objects;

/**
 * 把一个创作动作包装成 ToolExecutor。
 * 需确认的写操作（WRITE_CONFIRM）的 execute 只返回 NEEDS_CONFIRMATION，绝不调用真实执行器；
 * 真正写入由作者确认后，经同一 handler 完成——即“模型只能提议、执行权在作者”。
 */
public final class StudioActionTool implements ToolExecutor {
    @FunctionalInterface
    public interface Handler { Result execute(String arguments, Runnable beforeCommit); }

    public static final String NEEDS_CONFIRMATION = "NEEDS_CONFIRMATION";

    private final StudioAction action;
    private final Handler handler;

    public StudioActionTool(StudioAction action, Handler handler) {
        this.action = Objects.requireNonNull(action);
        this.handler = Objects.requireNonNull(handler);
    }

    public StudioAction action() { return action; }

    public ToolDefinition definition() {
        return new ToolDefinition(action.toolName(), action.description(), action.parametersJson());
    }

    public Result execute(String arguments) { return execute(arguments, () -> {}); }

    @Override
    public Result execute(String arguments, Runnable beforeCommit) {
        if (!action.modelMayExecuteDirectly()) {
            // 写操作：不执行 handler，退回一张“待确认”卡，等作者点确认后再走 handler。
            return new Result(NEEDS_CONFIRMATION,
                    "{\"status\":\"NEEDS_CONFIRMATION\",\"action\":\"" + action.toolName() + "\",\"needsConfirmation\":true}");
        }
        return handler.execute(arguments, beforeCommit);
    }
}
