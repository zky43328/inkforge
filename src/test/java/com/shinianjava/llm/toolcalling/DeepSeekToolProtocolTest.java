package com.shinianjava.llm.toolcalling;

import com.shinianjava.llm.ModelCallException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DeepSeekToolProtocolTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ToolDefinition READ = new ToolDefinition("read_accepted_outline", "只读已采用大纲",
            "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}");

    @Test
    void preservesBothCallsAndReturnsTheirResultsWithOriginalIds() {
        var result = DeepSeekToolProtocol.decodeResponse("""
                {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":"先读取",
                "tool_calls":[
                {"id":"call-1","type":"function","function":{"name":"read_accepted_outline","arguments":"{  }"}},
                {"id":"call-2","type":"function","function":{"name":"unknown_tool","arguments":"{}"}}]}}]}
                """);
        assertEquals("tool_calls", result.finishReason());
        assertEquals("先读取", result.assistantMessage().content());
        assertEquals(List.of("call-1", "call-2"), result.assistantMessage().toolCalls().stream().map(ToolCall::id).toList());
        assertEquals("{  }", result.assistantMessage().toolCalls().get(0).arguments());
        var messages = List.of(ToolMessage.user("分析大纲"), result.assistantMessage(),
                ToolMessage.tool("call-1", "{\"status\":\"OK\",\"outline\":{\"version\":7,\"content\":\"真实中段\"}}"),
                ToolMessage.tool("call-2", "{\"status\":\"UNKNOWN_TOOL\"}"));
        var request = MAPPER.readTree(DeepSeekToolProtocol.encodeRequest("offline", "只读", messages, List.of(READ), 2048));
        var wire = request.path("messages");
        assertEquals("system", wire.get(0).path("role").asString());
        assertEquals("user", wire.get(1).path("role").asString());
        assertEquals("assistant", wire.get(2).path("role").asString());
        assertEquals("{  }", wire.get(2).path("tool_calls").get(0).path("function").path("arguments").asString());
        assertEquals("unknown_tool", wire.get(2).path("tool_calls").get(1).path("function").path("name").asString());
        assertEquals("tool", wire.get(3).path("role").asString());
        assertEquals("call-1", wire.get(3).path("tool_call_id").asString());
        assertTrue(wire.get(3).path("content").asString().contains("真实中段"));
        assertEquals("call-2", wire.get(4).path("tool_call_id").asString());
        assertEquals(2, wire.get(2).path("tool_calls").size());
        assertEquals("function", request.path("tools").get(0).path("type").asString());
        assertFalse(request.path("tools").get(0).path("function").path("parameters").path("additionalProperties").asBoolean());
        assertEquals("auto", request.path("tool_choice").asString());
        assertEquals("disabled", request.path("thinking").path("type").asString());
        assertFalse(request.path("stream").asBoolean());
        assertEquals(2048, request.path("max_tokens").asInt());
    }

    @Test
    void nullContentIsAllowedForCallsAndInvalidArgumentJsonIsLeftForExecutor() {
        var raw = response("tool_calls", """
                {"role":"assistant","content":null,"tool_calls":[
                {"id":"c","type":"function","function":{"name":"read_accepted_outline","arguments":"not json"}}]}
                """);
        var message = DeepSeekToolProtocol.decodeResponse(raw).assistantMessage();
        assertNull(message.content());
        assertEquals("not json", message.toolCalls().get(0).arguments());
        var request = MAPPER.readTree(DeepSeekToolProtocol.encodeRequest("offline", "只读",
                List.of(ToolMessage.user("读"), message, ToolMessage.tool("c", "{\"status\":\"INVALID_TOOL_ARGUMENTS\"}")),
                List.of(READ), 2048));
        assertTrue(request.path("messages").get(2).path("content").isNull());
    }

    @Test
    void answerOnlyRequestPreservesEvidenceWithoutOfferingTools() {
        var call = new ToolCall("source", "function", READ.name(), "{}");
        var messages = List.of(ToolMessage.user("查原文"), ToolMessage.assistant(null, List.of(call)),
                ToolMessage.tool("source", "原文已读"));
        var request = MAPPER.readTree(com.shinianjava.llm.openai.ChatCompletionsProtocol.encodeRequest(
                "offline", "用已读资料作答", messages, List.of(), 2048));
        assertFalse(request.has("tools"));
        assertFalse(request.has("tool_choice"));
        assertEquals("source", request.at("/messages/3/tool_call_id").asText());
        assertEquals("原文已读", request.at("/messages/3/content").asText());
    }

    @Test
    void plainFinalAnswerHasNoCalls() {
        var result = DeepSeekToolProtocol.decodeResponse(response("stop", "{\"role\":\"assistant\",\"content\":\"回答\"}"));
        assertEquals("回答", result.assistantMessage().content());
        assertTrue(result.assistantMessage().toolCalls().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "null", "[]", "{\"choices\":[]}",
            "{\"choices\":[{},{}]}",
            "{\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"tool_calls\":{}}}]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"user\",\"content\":\"x\"}}]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":{}}}]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"a\",\"content\":\"b\"}}]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"x\"}}]} {}"
    })
    void rejectsInvalidProviderStructureAndDuplicateOrTrailingJson(String raw) {
        assertFailure(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE, raw);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"id\":\"\",\"type\":\"function\",\"function\":{\"name\":\"read\",\"arguments\":\"{}\"}}",
            "{\"id\":\"c\",\"type\":\"shell\",\"function\":{\"name\":\"read\",\"arguments\":\"{}\"}}",
            "{\"id\":\"c\",\"type\":\"function\",\"function\":{\"name\":\"\",\"arguments\":\"{}\"}}",
            "{\"id\":\"c\",\"type\":\"function\",\"function\":{\"name\":\"read\",\"arguments\":{}}}",
            "{\"id\":\"c\",\"type\":\"function\",\"function\":{\"name\":\"read\"}}"
    })
    void rejectsMalformedToolCallFields(String call) {
        assertFailure(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE,
                response("tool_calls", "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[" + call + "]}"));
    }

    @Test
    void rejectsDuplicateIdsInOneResponse() {
        String call = "{\"id\":\"c\",\"type\":\"function\",\"function\":{\"name\":\"read\",\"arguments\":\"{}\"}}";
        assertFailure(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE,
                response("tool_calls", "{\"role\":\"assistant\",\"tool_calls\":[" + call + "," + call + "]}"));
    }

    @Test
    void rejectsFinishReasonAndCallMismatches() {
        assertFailure(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE,
                response("tool_calls", "{\"role\":\"assistant\",\"content\":\"x\",\"tool_calls\":[]}"));
        String message = "{\"role\":\"assistant\",\"tool_calls\":[{\"id\":\"c\",\"type\":\"function\",\"function\":{\"name\":\"read\",\"arguments\":\"{}\"}}]}";
        assertFailure(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE, response("stop", message));
        assertFailure(ModelCallException.FailureCode.OUTPUT_TRUNCATED, response("length", message));
        assertFailure(ModelCallException.FailureCode.UNEXPECTED_FINISH_REASON,
                response("content_filter", "{\"role\":\"assistant\",\"content\":\"x\"}"));
        assertFailure(ModelCallException.FailureCode.EMPTY_MODEL_OUTPUT,
                response("stop", "{\"role\":\"assistant\",\"content\":\"  \"}"));
    }

    @Test
    void rejectsMissingOrDuplicateToolResultsBeforeSendingNextRequest() {
        var call = ToolMessage.assistant(null, List.of(new ToolCall("c", "function", "read_accepted_outline", "{}")));
        assertInvalidRequest(List.of(ToolMessage.user("读"), call));
        assertInvalidRequest(List.of(ToolMessage.user("读"), ToolMessage.tool("other", "{}")));
        assertInvalidRequest(List.of(ToolMessage.user("读"), call, ToolMessage.tool("c", "{}"), ToolMessage.tool("c", "{}")));
        assertInvalidRequest(List.of(ToolMessage.user("读"), call, ToolMessage.assistant("跳过读取结果")));
        assertInvalidRequest(List.of(ToolMessage.user("读"), call, ToolMessage.tool("c", "{}"), call, ToolMessage.tool("c", "{}")));
    }

    @Test
    void copiesMessageCollectionsInsteadOfAllowingLaterMutation() {
        var calls = new ArrayList<>(List.of(new ToolCall("c", "function", "read", "{}")));
        var message = ToolMessage.assistant(null, calls);
        calls.clear();
        assertEquals(1, message.toolCalls().size());
        assertThrows(UnsupportedOperationException.class, () -> message.toolCalls().clear());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "{}", "{\"type\":\"array\"}", "{\"type\":\"object\",\"type\":\"object\"}", "{\"type\":\"object\"} {}"})
    void rejectsInvalidBackendToolSchema(String schema) {
        assertThrows(IllegalArgumentException.class, () -> DeepSeekToolProtocol.encodeRequest("offline", "只读",
                List.of(ToolMessage.user("读")), List.of(new ToolDefinition("read", "读取", schema)), 2048));
    }

    @Test
    void rejectsDuplicateRegisteredNames() {
        assertThrows(IllegalArgumentException.class, () -> DeepSeekToolProtocol.encodeRequest("offline", "只读",
                List.of(ToolMessage.user("读")), List.of(READ, READ), 2048));
    }

    private static String response(String reason, String message) {
        return "{\"choices\":[{\"finish_reason\":\"" + reason + "\",\"message\":" + message + "}]}";
    }

    private static void assertFailure(ModelCallException.FailureCode code, String raw) {
        var error = assertThrows(ModelCallException.class, () -> DeepSeekToolProtocol.decodeResponse(raw));
        assertEquals(code, error.failureCode());
        assertFalse(error.getMessage().contains(raw));
    }

    private static void assertInvalidRequest(List<ToolMessage> messages) {
        assertThrows(IllegalArgumentException.class,
                () -> DeepSeekToolProtocol.encodeRequest("offline", "只读", messages, List.of(READ), 2048));
    }
}
