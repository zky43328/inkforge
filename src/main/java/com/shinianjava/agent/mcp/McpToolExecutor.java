package com.shinianjava.agent.mcp;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Objects;

/** 把一个 MCP 工具适配成 Agent 工具层的 {@link ToolExecutor}，可直接注册进 ToolLoop。 */
public final class McpToolExecutor implements ToolExecutor {
    private final McpClient client;
    private final McpTool tool;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public McpToolExecutor(McpClient client, McpTool tool) {
        this.client = Objects.requireNonNull(client);
        this.tool = Objects.requireNonNull(tool);
    }

    @Override
    public ToolDefinition definition() {
        String description = tool.description() == null || tool.description().isBlank()
                ? "MCP 工具" : tool.description();
        String schema = tool.inputSchema() == null || tool.inputSchema().isBlank()
                ? "{\"type\":\"object\"}" : tool.inputSchema();
        return new ToolDefinition(tool.name(), description, schema);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Result execute(String arguments) {
        try {
            Map<String, Object> args = arguments == null || arguments.isBlank()
                    ? Map.of() : json.readValue(arguments, Map.class);
            McpCallResult result = client.callTool(tool.name(), args);
            String content = result.text() == null || result.text().isBlank() ? "{\"status\":\"OK\"}" : result.text();
            return new Result(result.error() ? "MCP_ERROR" : "OK", content);
        } catch (RuntimeException failure) {
            return new Result("MCP_ERROR", "{\"status\":\"MCP_ERROR\"}");
        }
    }
}
