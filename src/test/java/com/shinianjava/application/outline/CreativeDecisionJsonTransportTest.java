package com.shinianjava.application.outline;

import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.*;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the real serialized provider request; only network I/O is substituted. */
class CreativeDecisionJsonTransportTest {
    static final JsonMapper JSON = new JsonMapper();
    static final String DECISION = """
            {"schemaVersion":"creative-turn-v2","action":"ASK_DETAILS","reason":"确认作者想要的结尾",
             "reply":"你希望信中带来什么消息？","evidence":[{"messageIndex":0,"quote":"灯塔里有一封信"}],
             "requirementKeys":[],"requirementChanges":[]}
            """;

    FirstOutlineInput input() {
        return new FirstOutlineInput(new Work("json-work", "灯塔来信"),
                new WorkRequirementSnapshot("json-work", 0, List.of()),
                List.of(new ChatMessage("user", "灯塔里有一封信")));
    }

    @Test void creativeDecisionEnablesProviderJsonModeInTheActualWirePayload() {
        var client = new CaptureClient();
        var decision = new DeepSeekCreativeTurnInterpreter(client).interpret(input());
        assertEquals(CreativeTurnDecision.Action.ASK_DETAILS, decision.action());
        assertEquals(1, client.requests.size());
        var request = client.requests.get(0);
        assertEquals("json_object", request.path("response_format").path("type").asString());
        assertEquals("offline", request.path("model").asString());
        assertEquals(1024, request.path("max_tokens").asInt());
        assertFalse(request.path("stream").asBoolean());
        assertEquals("disabled", request.path("thinking").path("type").asString());
        assertEquals(List.of(1500L), client.timeouts);
        assertTrue(request.path("messages").get(0).path("content").asString().toLowerCase().contains("json"));
        var data = JSON.readTree(request.path("messages").get(1).path("content").asString());
        assertEquals(0, data.path("currentAuthorMessage").path("messageIndex").asInt());
        assertEquals("灯塔里有一封信", data.path("currentAuthorMessage").path("content").asString());
    }

    @Test void jsonModeIsTaskSpecificAndDoesNotLeakIntoProseOrToolRequests() throws Exception {
        var client = new CaptureClient();
        new DeepSeekCreativeTurnInterpreter(client).interpret(input());
        var history = List.of(new ChatMessage("user", "继续"));
        client.chat("讨论", history);
        client.complete("回复", history);
        client.complete("生成大纲", history, 8192);
        client.completeWithTools("只读工具", List.of(ToolMessage.user("查看大纲")),
                List.of(new ToolDefinition("read_outline", "读取大纲", "{\"type\":\"object\"}")), 2048, 1000);
        for (var request : client.requests.subList(1, 5)) {
            assertFalse(request.has("response_format"));
        }
        assertEquals(List.of(1024, 1024, 1024, 8192, 2048),
                client.requests.stream().map(r -> r.path("max_tokens").asInt()).toList());
    }

    @ParameterizedTest @ValueSource(strings = {"fenced", "trailing", "duplicate"})
    void jsonModeStillRejectsMalformedOutputWithoutExtractingOrRepairingIt(String variant) {
        var client = new CaptureClient();
        client.content = switch (variant) {
            case "fenced" -> "```json\n" + DECISION + "\n```";
            case "trailing" -> DECISION + " {}";
            default -> DECISION.replace("\"action\":\"ASK_DETAILS\"", "\"action\":\"ASK_DETAILS\",\"action\":\"GENERATE_OUTLINE\"");
        };
        var failure = assertThrows(ModelCallException.class,
                () -> new DeepSeekCreativeTurnInterpreter(client).interpret(input()));
        assertEquals(ModelCallException.FailureCode.INVALID_DECISION_JSON, failure.failureCode());
        assertEquals(ModelCallException.Stage.CREATIVE_DECISION, failure.stage());
        assertEquals(1, client.requests.size()); // no hidden retries
    }

    @Test void validJsonStillCannotBypassSourceEvidenceChecks() {
        var client = new CaptureClient();
        client.content = DECISION.replace("灯塔里有一封信", "作者没有说过的话");
        var failure = assertThrows(ModelCallException.class,
                () -> new DeepSeekCreativeTurnInterpreter(client).interpret(input()));
        assertEquals(ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE, failure.failureCode());
    }

    @Test void whitespaceOnlyJsonModeResponseIsRejectedWithoutRetry() {
        var client = new CaptureClient();
        client.content = "   \n   ";
        var failure = assertThrows(ModelCallException.class,
                () -> new DeepSeekCreativeTurnInterpreter(client).interpret(input()));
        assertEquals(ModelCallException.FailureCode.EMPTY_MODEL_OUTPUT, failure.failureCode());
        assertEquals(1, client.requests.size());
    }

    @Test void truncatedJsonIsNotAcceptedAsACompleteDecision() {
        var client = new CaptureClient();
        client.content = "{\"schemaVersion\":";
        client.finish = "length";
        var failure = assertThrows(ModelCallException.class,
                () -> new DeepSeekCreativeTurnInterpreter(client).interpret(input()));
        assertEquals(ModelCallException.FailureCode.OUTPUT_TRUNCATED, failure.failureCode());
        assertEquals(1, client.requests.size());
    }

    static class CaptureClient extends DeepSeekClient {
        final List<JsonNode> requests = new ArrayList<>();
        final List<Long> timeouts = new ArrayList<>();
        String content = DECISION;
        String finish = "stop";
        CaptureClient() { super("offline", 1500); }
        @Override protected String sendCompletionPayload(String body, long timeoutMillis) {
            requests.add(JSON.readTree(body));
            timeouts.add(timeoutMillis);
            return JSON.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", finish,
                    "message", Map.of("role", "assistant", "content", content)))));
        }
    }
}
