package com.shinianjava.agent.mcp;

import com.shinianjava.agent.harness.ToolExecutor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MCP 工具能被适配成 ToolExecutor 并注册成 ToolLoop 的可用工具集。 */
class McpToolExecutorTest {

    @Test
    void registerAsToolExecutorsAndExecute() {
        var server = new McpClientTest.FakeServerTransport();
        try (var client = new McpClient(server)) {
            client.initialize();
            var executors = McpTools.toExecutors(client, client.listTools());

            assertTrue(executors.containsKey("word_count"), "应能注册 word_count 为工具");
            ToolExecutor executor = executors.get("word_count");
            assertEquals("word_count", executor.definition().name());
            assertTrue(executor.definition().parametersJson().contains("object"));

            ToolExecutor.Result result = executor.execute("{\"text\":\"拾念\"}");
            assertEquals("OK", result.status());
            assertTrue(result.content().contains("2字"), "应返回 MCP server 的调用结果");
        }
    }
}
