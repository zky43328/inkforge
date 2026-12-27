package com.shinianjava.agent.mcp;

import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.toolcalling.ToolCall;
import com.shinianjava.llm.toolcalling.ToolCallingModel;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.llm.toolcalling.ToolModelCompletion;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证：把 MCP 工具接入 ToolLoop，工具循环会真实执行 MCP 工具并把结果回填给模型。 */
class McpToolLoopTest {

    /** 内存 MCP server：提供 read_file 工具。 */
    static final class FakeMcp implements McpTransport {
        private final JsonMapper json = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        int calls = 0;

        @Override
        public JsonNode request(long id, String method, Map<String, Object> params) {
            try {
                return switch (method) {
                    case "initialize" -> json.readTree(
                            "{\"protocolVersion\":\"2024-11-05\",\"serverInfo\":{\"name\":\"fake-fs\"}}");
                    case "tools/list" -> json.readTree(
                            "{\"tools\":[{\"name\":\"read_file\",\"description\":\"读文件\","
                                    + "\"inputSchema\":{\"type\":\"object\"}}]}");
                    case "tools/call" -> {
                        calls++;
                        yield json.readTree(
                                "{\"content\":[{\"type\":\"text\",\"text\":\"主角：林墨，私家侦探。\"}]}");
                    }
                    default -> throw new IllegalArgumentException("未知方法：" + method);
                };
            } catch (RuntimeException failure) {
                throw failure;
            }
        }

        @Override
        public void notify(String method, Map<String, Object> params) { }

        @Override
        public void close() { }
    }

    /** 脚本化模型：第一轮要求调用 read_file；第二轮给出基于工具结果的最终答案。 */
    static final class ScriptedModel implements ToolCallingModel {
        int step = 0;
        List<ToolMessage> lastMessages = List.of();

        @Override public boolean supportsToolCalling() { return true; }

        @Override public String modelName() { return "fake-scripted"; }

        @Override public ToolModelCompletion completeWithTools(String systemPrompt, List<ToolMessage> messages,
                List<ToolDefinition> tools, int maxOutputTokens, long timeoutMillis) {
            lastMessages = List.copyOf(messages);
            step++;
            if (step == 1) {
                var call = new ToolCall("call-1", "function", "read_file", "{\"path\":\"story.md\"}");
                return new ToolModelCompletion(ToolMessage.assistant("", List.of(call)), "tool_calls");
            }
            return new ToolModelCompletion(ToolMessage.assistant("根据资料：主角是林墨。"), "stop");
        }
    }

    @Test
    void toolLoopExecutesMcpToolAndFeedsResultBack() {
        var fake = new FakeMcp();
        try (var client = new McpClient(fake)) {
            client.initialize();
            var executors = McpTools.toExecutors(client, client.listTools());
            var model = new ScriptedModel();
            var loop = new ToolLoop(model, new ToolLoop.Limits(4, 3, 2, 1024, 60_000, 8192), System::nanoTime);
            var task = new ToolLoop.Task("run1", "w1", "c1", "主角是谁？", "你是助手",
                    List.of(ToolMessage.user("主角是谁？")), null, "demo", "p1", "t1", Map.<String, Long>of());

            var result = loop.run(task, executors, () -> {});

            assertEquals("根据资料：主角是林墨。", result.text());
            assertEquals(1, fake.calls, "ToolLoop 应真实调用了一次 MCP 工具");
            assertTrue(model.lastMessages.stream()
                            .anyMatch(m -> "tool".equals(m.role()) && m.content().contains("林墨")),
                    "第二轮模型应看到 MCP 工具回填的真实结果");
        }
    }
}
