package com.shinianjava.agent.tool.studio;

import com.shinianjava.agent.harness.ToolExecutor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 由「阶段白名单 + 已提供的动作处理器」组装成 ToolLoop 可用的 {@code Map<name, ToolExecutor>}。
 * 只暴露当前阶段合法、且确有处理器绑定的动作——白名单外的动作不会进入 loop。
 */
public final class StudioActionTools {
    private StudioActionTools() {}

    public static Map<String, ToolExecutor> executors(String stage,
                                                      Map<StudioAction, StudioActionTool.Handler> handlers) {
        Objects.requireNonNull(handlers);
        var map = new LinkedHashMap<String, ToolExecutor>();
        for (var action : StudioActionRegistry.legalFor(stage)) {
            var handler = handlers.get(action);
            if (handler != null) map.put(action.toolName(), new StudioActionTool(action, handler));
        }
        return Collections.unmodifiableMap(map);
    }
}
