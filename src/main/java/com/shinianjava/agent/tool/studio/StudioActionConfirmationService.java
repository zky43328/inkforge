package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 路线B：写操作（采用大纲/覆盖章节/改记忆）的“待作者确认”闭环。
 * 模型只能 propose（登记待确认，绑定执行器），绝不立即执行；作者 confirm(id) 才真正写入，cancel 不执行。
 * 兼容两种绑定：构造时按动作给执行器表（旧），或 propose 时直接绑定本次执行器（4b）。
 */
public final class StudioActionConfirmationService {
    public record Pending(String id, StudioAction action, String actionName, String summary, String quote) {}
    private record Entry(Pending pending, StudioActionTool.Handler handler) {}

    private final Map<StudioAction, StudioActionTool.Handler> handlers;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final int capacity;
    private int seq;

    public StudioActionConfirmationService() { this(Map.of(), 256); }
    public StudioActionConfirmationService(int capacity) { this(Map.of(), capacity); }
    public StudioActionConfirmationService(Map<StudioAction, StudioActionTool.Handler> handlers) { this(handlers, 256); }

    public StudioActionConfirmationService(Map<StudioAction, StudioActionTool.Handler> handlers, int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("待确认容量必须为正数");
        this.handlers = Map.copyOf(handlers);
        this.capacity = capacity;
    }

    /** 旧入口：按动作从构造时的处理器表取执行器（可能为 null）。 */
    public synchronized Pending propose(StudioAction action, String summary, String quote) {
        return register(action, summary, quote, handlers.get(action));
    }

    /** 4b 入口：为本次待确认直接绑定执行器（闭包携带当次 adopt 上下文）。 */
    public synchronized Pending propose(StudioAction action, String summary, String quote, StudioActionTool.Handler handler) {
        return register(action, summary, quote, Objects.requireNonNull(handler, "必须绑定作者确认后的执行动作"));
    }

    private Pending register(StudioAction action, String summary, String quote, StudioActionTool.Handler handler) {
        if (action.modelMayExecuteDirectly())
            throw new IllegalArgumentException("只有需确认的写操作才能登记为待确认：" + action.toolName());
        var id = "confirm-" + (++seq);
        var pending = new Pending(id, action, action.toolName(), summary, quote);
        entries.put(id, new Entry(pending, handler));
        while (entries.size() > capacity) {
            var it = entries.keySet().iterator();
            it.next();
            it.remove();
        }
        return pending;
    }

    public synchronized List<Pending> list() {
        return entries.values().stream().map(Entry::pending).toList();
    }

    /** 作者确认：取出并真正执行绑定动作。不存在/已取消返回 NOT_FOUND，未绑定处理器返回 UNSUPPORTED。 */
    public synchronized ToolExecutor.Result confirm(String id, String arguments, Runnable beforeCommit) {
        var entry = entries.remove(id);
        if (entry == null) return new ToolExecutor.Result("NOT_FOUND", "{\"status\":\"NOT_FOUND\"}");
        if (entry.handler() == null) return new ToolExecutor.Result("UNSUPPORTED", "{\"status\":\"UNSUPPORTED\"}");
        return entry.handler().execute(arguments, beforeCommit);
    }

    /** 作者取消：丢弃，不执行。 */
    public synchronized boolean cancel(String id) { return entries.remove(id) != null; }
}
