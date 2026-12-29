package com.shinianjava.agent.mcp;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 极简 MCP 客户端：initialize 握手 → tools/list 发现工具 → tools/call 调用工具。 */
public final class McpClient implements AutoCloseable {
    private record ToolsList(List<ToolDef> tools) {}
    private record ToolDef(String name, String description, JsonNode inputSchema, JsonNode annotations) {}
    private record ToolCallResult(List<Content> content, Boolean isError) {}
    private record Content(String type, String text) {}

    private final McpTransport transport;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private long nextId = 1;

    public McpClient(McpTransport transport) {
        this.transport = Objects.requireNonNull(transport);
    }

    public void initialize() {
        initialize("2024-11-05");
    }

    public String initialize(String version) {
        var result = transport.request(nextId++, "initialize", Map.of(
                "protocolVersion", version,
                "capabilities", Map.of(),
                "clientInfo", Map.of("name", "inkforge", "version", "1.0")));
        String negotiated = result.path("protocolVersion").asString();
        transport.negotiatedProtocol(negotiated);
        transport.notify("notifications/initialized", Map.of());
        return negotiated;
    }

    public List<McpTool> listTools() {
        JsonNode result = transport.request(nextId++, "tools/list", Map.of());
        var parsed = read(result, ToolsList.class);
        var tools = new ArrayList<McpTool>();
        for (var def : parsed.tools()) {
            String schema = def.inputSchema() == null ? "{}" : def.inputSchema().toString();
            var hint = def.annotations() == null ? null : def.annotations().get("readOnlyHint");
            tools.add(new McpTool(def.name(), def.description(), schema, hint != null && hint.isBoolean() && hint.asBoolean()));
        }
        return List.copyOf(tools);
    }

    public McpCallResult callTool(String name, Map<String, Object> arguments) {
        JsonNode result = transport.request(nextId++, "tools/call",
                Map.of("name", name, "arguments", arguments == null ? Map.of() : arguments));
        var parsed = read(result, ToolCallResult.class);
        StringBuilder text = new StringBuilder();
        if (parsed.content() != null) {
            for (var content : parsed.content()) {
                if ("text".equals(content.type()) && content.text() != null) text.append(content.text());
            }
        }
        return new McpCallResult(text.toString(), Boolean.TRUE.equals(parsed.isError()));
    }

    private <T> T read(JsonNode node, Class<T> type) {
        try {
            return json.readValue(node.toString(), type);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("解析 MCP 响应失败", failure);
        }
    }

    @Override
    public void close() {
        transport.close();
    }
}
