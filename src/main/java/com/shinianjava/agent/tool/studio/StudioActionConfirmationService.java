package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 路线B：写操作（采用大纲/覆盖章节/改记忆）的“待作者确认”闭环。
 * 模型只能 propose（登记为待确认），绝不立即执行；只有作者 confirm(id) 才真正调用写 handler，
 * cancel 或不存在则不执行。确认前对外部世界零副作用。
 */
public final class StudioActionConfirmationService {
    public record Pending(String id, StudioAction action, String actionName, String summary, String quote) {}

    private final Map<StudioAction, StudioActionTool.Handler> handlers;
    private final Map<String, Pending> pending = new LinkedHashMap<>();
    private final int capacity;
    private int seq;

    public StudioActionConfirmationService(Map<StudioAction, StudioActionTool.Handler> handlers) {
        this(handlers, 256);
    }

    public StudioActionConfirmationService(Map<StudioAction, StudioActionTool.Handler> handlers, int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("待确认容量必须为正数");
        this.handlers = Map.copyOf(handlers);
        this.capacity = capacity;
    }

    /** 登记一个待确认的写操作提议；仅允许需确认的写动作。绝不执行。 */
    public synchronized Pending propose(StudioAction action, String summary, String quote) {
        if (action.modelMayExecuteDirectly())
            throw new IllegalArgumentException("只有需确认的写操作才能登记为待确认：" + action.toolName());
        var id = "confirm-" + (++seq);
        var item = new Pending(id, action, action.toolName(), summary, quote);
        pending.put(id, item);
        while (pending.size() > capacity) {
            var it = pending.keySet().iterator();
            it.next();
            it.remove();
        }
        return item;
    }

    public synchronized List<Pending> list() { return List.copyOf(pending.values()); }

    /** 作者确认：取出并真正执行写 handler。不存在/已取消返回 NOT_FOUND，未绑处理器返回 UNSUPPORTED。 */
    public synchronized ToolExecutor.Result confirm(String id, String arguments, Runnable beforeCommit) {
        var item = pending.remove(id);
        if (item == null) return new ToolExecutor.Result("NOT_FOUND", "{\"status\":\"NOT_FOUND\"}");
        var handler = handlers.get(item.action());
        if (handler == null) return new ToolExecutor.Result("UNSUPPORTED", "{\"status\":\"UNSUPPORTED\"}");
        return handler.execute(arguments, beforeCommit);
    }

    /** 作者取消：丢弃，不执行。 */
    public synchronized boolean cancel(String id) { return pending.remove(id) != null; }
}
