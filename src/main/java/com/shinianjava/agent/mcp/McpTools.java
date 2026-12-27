package com.shinianjava.agent.mcp;

import com.shinianjava.agent.harness.ToolExecutor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 把 MCP server 暴露的工具批量适配成 ToolLoop 可用的 {@code Map<name, ToolExecutor>}。 */
public final class McpTools {
    private McpTools() {}

    public static Map<String, ToolExecutor> toExecutors(McpClient client, List<McpTool> tools) {
        var executors = new LinkedHashMap<String, ToolExecutor>();
        for (McpTool tool : tools) {
            executors.put(tool.name(), new McpToolExecutor(client, tool));
        }
        return executors;
    }
}
