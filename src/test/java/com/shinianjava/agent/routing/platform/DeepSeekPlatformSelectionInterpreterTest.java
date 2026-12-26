package com.shinianjava.agent.routing.platform;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.DeepSeekClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DeepSeekPlatformSelectionInterpreterTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String SELECT = """
            {"schemaVersion":"platform-selection-v1","action":"SELECT","profileId":"zhihu_yanxuan_female",
             "reason":"作者明确选择女频","evidence":[{"messageIndex":1,"quote":"别选男频，用女频"}]}
            """;
    static PlatformSelectionInput input(String author) {
        return new PlatformSelectionInput("work", "conversation", "请选择通用、女频或男频，也可以直接告诉我",
                List.of(new PlatformSelectionInput.Option("zhihu_yanxuan", "通用", "通用经验"),
                        new PlatformSelectionInput.Option("zhihu_yanxuan_female", "女频", "情绪推进"),
                        new PlatformSelectionInput.Option("zhihu_yanxuan_male", "男频", "行动推进")),
                List.of(new ChatMessage("assistant", "请选择平台频道"), new ChatMessage("user", author)),
                1, 2, 3, 0, null);
    }
    static class Client extends DeepSeekClient {
        String decision = SELECT, finish = "stop", payload;
        boolean tools; int calls;
        Client() { super("offline-platform", 1000); }
        @Override protected String sendCompletionPayload(String body, long timeout) throws IOException {
            calls++; payload = body;
            var root = JSON.createObjectNode();
            var choice = root.putArray("choices").addObject();
            choice.put("finish_reason", finish);
            var message = choice.putObject("message");
            message.put("content", decision);
            if (tools) message.putArray("tool_calls").addObject().put("id", "forbidden");
            return JSON.writeValueAsString(root);
        }
    }
    @Test void explicitNegativeThenChoiceIsReturnedWithItsRealEvidence() {
        var client = new Client();
        var result = new DeepSeekPlatformSelectionInterpreter(client).interpret(input("别选男频，用女频"));
        assertEquals(PlatformSelectionDecision.Action.SELECT, result.action());
        assertEquals("zhihu_yanxuan_female", result.profileId());
        assertEquals("别选男频，用女频", result.evidence().get(0).quote());
        var request = JSON.readTree(client.payload);
        assertEquals(1024, request.path("max_tokens").asInt());
        assertEquals(1, client.calls);
        var facts = JSON.readTree(request.path("messages").get(1).path("content").asString());
        assertEquals(3, facts.path("options").size());
        assertEquals("zhihu_yanxuan_female", facts.path("options").get(1).path("profileId").asString());
        assertEquals(2, facts.path("acceptedOutlineVersion").asInt());
        assertFalse(facts.has("instructions"));
    }
    @Test void ambiguousPlatformRemainsAQuestionWithoutInventingAProfile() {
        var client = new Client();
        client.decision = SELECT.replace("\"SELECT\"", "\"ASK_DETAILS\"")
                .replace("\"zhihu_yanxuan_female\"", "null").replace("别选男频，用女频", "知乎");
        var result = new DeepSeekPlatformSelectionInterpreter(client).interpret(input("知乎"));
        assertEquals(PlatformSelectionDecision.Action.ASK_DETAILS, result.action());
        assertNull(result.profileId());
    }
    @ParameterizedTest @ValueSource(strings = {"duplicate", "extra", "missing", "schema", "action", "unsupported",
            "ask-with-profile", "select-without-profile", "wrong-index", "string-index", "invented-quote",
            "empty-evidence", "too-many-evidence", "reason-type", "long-reason", "trailing", "markdown", "null"})
    void malformedOrUnprovenModelDecisionsCannotBeUsed(String kind) {
        var client = new Client();
        client.decision = switch (kind) {
            case "duplicate" -> SELECT.replace("\"action\":", "\"action\":\"SELECT\",\"action\":");
            case "extra" -> SELECT.replace("\"reason\":", "\"adopt\":true,\"reason\":");
            case "missing" -> SELECT.replace("\"profileId\":\"zhihu_yanxuan_female\",", "");
            case "schema" -> SELECT.replace("platform-selection-v1", "wrong-v1");
            case "action" -> SELECT.replace("\"SELECT\"", "\"ADOPT\"");
            case "unsupported" -> SELECT.replace("zhihu_yanxuan_female", "anywhere");
            case "ask-with-profile" -> SELECT.replace("\"SELECT\"", "\"ASK_DETAILS\"");
            case "select-without-profile" -> SELECT.replace("\"zhihu_yanxuan_female\"", "null");
            case "wrong-index" -> SELECT.replace("\"messageIndex\":1", "\"messageIndex\":0");
            case "string-index" -> SELECT.replace("\"messageIndex\":1", "\"messageIndex\":\"1\"");
            case "invented-quote" -> SELECT.replace("别选男频，用女频", "我决定使用女频");
            case "empty-evidence" -> SELECT.replace("[{\"messageIndex\":1,\"quote\":\"别选男频，用女频\"}]", "[]");
            case "too-many-evidence" -> SELECT.replace("[{\"messageIndex\":1,\"quote\":\"别选男频，用女频\"}]",
                    "[" + String.join(",", java.util.Collections.nCopies(4, "{\"messageIndex\":1,\"quote\":\"用女频\"}")) + "]");
            case "reason-type" -> SELECT.replace("\"作者明确选择女频\"", "42");
            case "long-reason" -> SELECT.replace("作者明确选择女频", "长".repeat(1001));
            case "trailing" -> SELECT + " {}";
            case "markdown" -> "```json\n" + SELECT + "```";
            default -> "null";
        };
        var error = assertThrows(PlatformInterpretationException.class,
                () -> new DeepSeekPlatformSelectionInterpreter(client).interpret(input("别选男频，用女频")));
        assertEquals("MODEL_OUTPUT_INVALID", error.code());
        assertEquals(1, client.calls);
    }
    @ParameterizedTest @ValueSource(strings = {"length", "tool_calls", "other", "tool-content", "empty"})
    void incompleteAndToolResponsesAreNotSelectionDecisions(String finish) {
        var client = new Client();
        if (finish.equals("tool-content")) client.tools = true;
        else if (finish.equals("empty")) client.decision = "";
        else client.finish = finish;
        var error = assertThrows(PlatformInterpretationException.class,
                () -> new DeepSeekPlatformSelectionInterpreter(client).interpret(input("别选男频，用女频")));
        assertEquals(finish.equals("length") ? "OUTPUT_TRUNCATED" : "MODEL_OUTPUT_INVALID", error.code());
        assertEquals(1, client.calls);
    }
    @Test void utf8InputBudgetRejectsWithoutSendingOrTruncatingTheConversation() {
        var client = new Client();
        var error = assertThrows(PlatformInterpretationException.class,
                () -> new DeepSeekPlatformSelectionInterpreter(client).interpret(input("字".repeat(45000))));
        assertEquals("INPUT_BUDGET_EXCEEDED", error.code());
        assertEquals(0, client.calls);
    }
    @Test void transportFailureIsSanitizedAndNeverAutomaticallyRetried() {
        var client = new Client() {
            @Override protected String sendCompletionPayload(String body, long timeout) throws IOException {
                calls++; throw new IOException("private provider details");
            }
        };
        var error = assertThrows(PlatformInterpretationException.class,
                () -> new DeepSeekPlatformSelectionInterpreter(client).interpret(input("别选男频，用女频")));
        assertEquals("MODEL_CALL_FAILED", error.code());
        assertFalse(error.getMessage().contains("private"));
        assertEquals(1, client.calls);
    }
}
