package com.shinianjava.llm.toolcalling;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.llm.ModelCallException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DeepSeekToolClientTest {
    private static final ToolDefinition READ = new ToolDefinition("read_accepted_outline", "只读", "{\"type\":\"object\"}");

    @Test
    void sendsToolRequestUsingSharedTransportAndRemainingTime() throws Exception {
        var client = new CaptureClient();
        ToolCallingModel port = client;
        var result = port.completeWithTools("只读", List.of(ToolMessage.user("读大纲")), List.of(READ), 2048, 750);
        assertEquals("完成", result.assistantMessage().content());
        assertEquals(List.of(750L), client.timeouts);
        assertEquals(2048, client.requests.get(0).path("max_tokens").asInt());
        assertEquals("read_accepted_outline", client.requests.get(0).path("tools").get(0).path("function").path("name").asString());
        assertEquals("offline", client.requests.get(0).path("model").asString());
        client.completeWithTools("只读", List.of(ToolMessage.user("读大纲")), List.of(READ), 2048, 9000);
        assertEquals(List.of(750L, 1000L), client.timeouts);
    }

    @Test
    void legacyTextPathsKeepBudgetsAndDoNotReceiveToolDefinitions() throws Exception {
        var client = new CaptureClient();
        var messages = List.of(new ChatMessage("user", "灵感"));
        assertEquals("完成", client.chat("讨论", messages));
        assertEquals("完成", client.complete("讨论", messages).requireCompleteText());
        assertEquals("完成", client.complete("大纲", messages, 8192).requireCompleteText());
        assertEquals(List.of(1024, 1024, 8192), client.requests.stream().map(r -> r.path("max_tokens").asInt()).toList());
        assertEquals(List.of(1000L, 1000L, 1000L), client.timeouts);
        for (var request : client.requests) {
            assertFalse(request.has("tools"));
            assertFalse(request.has("tool_choice"));
            assertEquals("disabled", request.path("thinking").path("type").asString());
        }
    }

    @Test
    void sendsOriginalCallAndLinkedResultOnSecondTurn() throws Exception {
        var client = new CaptureClient();
        client.response = """
                {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                "tool_calls":[{"id":"read-7","type":"function","function":{"name":"read_accepted_outline","arguments":"{}"}}]}}]}
                """;
        var first = client.completeWithTools("只读", List.of(ToolMessage.user("中段冲突？")), List.of(READ), 2048, 1000);
        client.response = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"根据第7版，中段是亲人之间的信任冲突。\"}}]}";
        var second = client.completeWithTools("只读", List.of(ToolMessage.user("中段冲突？"), first.assistantMessage(),
                ToolMessage.tool("read-7", "{\"status\":\"OK\",\"outline\":{\"version\":7,\"content\":\"中段：亲人间的信任冲突\"}}")),
                List.of(READ), 2048, 750);
        var transcript = client.requests.get(1).path("messages");
        assertEquals("read-7", transcript.get(2).path("tool_calls").get(0).path("id").asString());
        assertEquals("tool", transcript.get(3).path("role").asString());
        assertEquals("read-7", transcript.get(3).path("tool_call_id").asString());
        assertTrue(transcript.get(3).path("content").asString().contains("亲人间的信任冲突"));
        assertEquals("stop", second.finishReason());
        assertTrue(second.assistantMessage().content().contains("第7版"));
        assertEquals(2, client.requests.size());
    }

    @Test
    void legacyCompleteStillRejectsCallsAndTruncation() throws Exception {
        var client = new CaptureClient();
        client.response = """
                {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                "tool_calls":[{"id":"c","type":"function","function":{"name":"read","arguments":"{}"}}]}}]}
                """;
        var calls = client.complete("旧生成", List.of());
        assertEquals(ModelCallException.FailureCode.TOOL_CALLS_NOT_SUPPORTED,
                assertThrows(ModelCallException.class, calls::requireCompleteText).failureCode());
        client.response = "{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"role\":\"assistant\",\"content\":\"半截\"}}]}";
        var truncated = client.complete("旧生成", List.of());
        assertEquals(ModelCallException.FailureCode.OUTPUT_TRUNCATED,
                assertThrows(ModelCallException.class, truncated::requireCompleteText).failureCode());
    }

    @Test
    void invalidBudgetsAndUnresolvedCallsNeverReachTransport() {
        var client = new CaptureClient();
        assertThrows(IllegalArgumentException.class,
                () -> client.completeWithTools("只读", List.of(ToolMessage.user("读")), List.of(READ), 0, 100));
        assertThrows(IllegalArgumentException.class,
                () -> client.completeWithTools("只读", List.of(ToolMessage.user("读")), List.of(READ), 2048, 0));
        assertThrows(IllegalArgumentException.class,
                () -> client.completeWithTools("只读", List.of(ToolMessage.user("读")), List.of(READ), 2048, -1));
        assertThrows(IllegalArgumentException.class,
                () -> client.completeWithTools("只读", List.of(ToolMessage.user("读"),
                        ToolMessage.assistant(null, List.of(new ToolCall("c", "function", "read", "{}")))), List.of(READ), 2048, 100));
        assertTrue(client.requests.isEmpty());
    }

    private static class CaptureClient extends DeepSeekClient {
        final ObjectMapper mapper = new ObjectMapper();
        final List<JsonNode> requests = new ArrayList<>();
        final List<Long> timeouts = new ArrayList<>();
        String response = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"完成\"}}]}";

        CaptureClient() { super("offline", 1000); }

        @Override protected String sendCompletionPayload(String body, long timeoutMillis) {
            requests.add(mapper.readTree(body));
            timeouts.add(timeoutMillis);
            return response;
        }
    }
}
