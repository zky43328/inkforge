package com.shinianjava.agent.mcp;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用内存假 MCP server 验证客户端协议流程（initialize / tools-list / tools-call），零外部依赖。 */
class McpClientTest {

    /** 内存 MCP server：按 method 返回固定 JSON-RPC result。 */
    static final class FakeServerTransport implements McpTransport {
        private final JsonMapper json = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        final List<String> notified = new java.util.ArrayList<>();

        @Override
        public JsonNode request(long id, String method, Map<String, Object> params) {
            try {
                return switch (method) {
                    case "initialize" -> json.readTree(
                            "{\"protocolVersion\":\"2024-11-05\",\"serverInfo\":{\"name\":\"fake\"}}");
                    case "tools/list" -> json.readTree(
                            "{\"tools\":[{\"name\":\"word_count\",\"description\":\"统计字数\","
                                    + "\"inputSchema\":{\"type\":\"object\"}}]}");
                    case "tools/call" -> {
                        @SuppressWarnings("unchecked")
                        var arguments = (Map<String, Object>) params.get("arguments");
                        String text = String.valueOf(arguments.get("text"));
                        yield json.readTree("{\"content\":[{\"type\":\"text\",\"text\":\""
                                + text.length() + "字\"}]}");
                    }
                    default -> throw new IllegalArgumentException("未知方法：" + method);
                };
            } catch (RuntimeException failure) {
                throw failure;
            }
        }

        @Override
        public void notify(String method, Map<String, Object> params) {
            notified.add(method);
        }

        @Override
        public void close() { }
    }

    @Test
    void initializeListsToolsAndCallsTool() {
        var server = new FakeServerTransport();
        try (var client = new McpClient(server)) {
            client.initialize();
            assertTrue(server.notified.contains("notifications/initialized"), "握手后应发送 initialized 通知");

            List<McpTool> tools = client.listTools();
            assertEquals(1, tools.size());
            assertEquals("word_count", tools.get(0).name());
            assertTrue(tools.get(0).inputSchema().contains("object"));

            McpCallResult result = client.callTool("word_count", Map.of("text", "你好世界"));
            assertEquals("4字", result.text());
            assertFalse(result.error());
        }
    }
}
