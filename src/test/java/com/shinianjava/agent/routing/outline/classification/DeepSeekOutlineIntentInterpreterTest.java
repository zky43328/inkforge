package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineClarificationContext;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.llm.ModelCallException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;

class DeepSeekOutlineIntentInterpreterTest {
    private static final String VALID = """
            {"schemaVersion":"outline-routing-v2","status":"UNDERSTOOD",
             "intents":[{"type":"ACCEPT_OUTLINE","targetRef":"outline:3",
              "evidence":[{"messageRef":"user:42","quote":"采用第3版"}]}],
             "relation":"SINGLE","revisionRequest":null,"ambiguityCode":null,"confidence":0.94}
            """;

    @Test
    void suppliesFrozenTargetStageCandidatesAndLimitedPreviousMessagesAsJson() {
        FakeClient client = new FakeClient(VALID);
        var result = new DeepSeekOutlineIntentInterpreter(client).interpret(input());

        assertEquals(Type.ACCEPT_OUTLINE, result.intents().get(0).type());
        assertEquals("outline:3", result.intents().get(0).targetRef());
        var sent = new ObjectMapper().readTree(client.messages.get(0).content());
        assertEquals("OUTLINE_REVIEW", sent.get("stage").asText());
        assertEquals(5, sent.get("candidates").size());
        assertEquals("outline:3", sent.get("selectedTargetRef").asText());
        assertEquals("user:42", sent.get("messageRef").asText());
        assertEquals("大纲全文", sent.get("currentOutline").asText());
        assertEquals(1, sent.get("previousMessages").size());
        assertTrue(sent.get("clarification").isNull());
        assertTrue(client.system.contains("不是执行许可"));
        assertTrue(client.system.contains("当前尚无有效待澄清问题记录"));
    }

    @Test
    void suppliesBackendQuestionSeparatelyFromCurrentAnswerAndItsEvidence() {
        String raw = VALID.replace("采用第3版", "好");
        FakeClient client = new FakeClient(raw);
        var result = new DeepSeekOutlineIntentInterpreter(client).interpret(clarifiedInput());
        var sent = new ObjectMapper().readTree(client.messages.get(0).content());
        var question = sent.get("clarification");
        assertEquals("q-1", question.get("id").asText());
        assertEquals("outline:3", question.get("targetRef").asText());
        assertEquals("user:40", question.get("originalMessageRef").asText());
        assertEquals("采用之前想再确认一下", question.get("originalUserMessage").asText());
        assertEquals("现在采用第3版吗？", question.get("question").asText());
        assertEquals("MISSING_CONTEXT", question.get("reasonCode").asText());
        assertTrue(question.get("revisionRequest").isNull());
        assertEquals("user:42", sent.get("messageRef").asText());
        assertEquals("好", sent.get("userMessage").asText());
        assertEquals("user:42", result.intents().get(0).evidence().get(0).messageRef());
        assertTrue(client.system.contains("证据仍只能引用当前回答"));
    }

    @Test
    void questionContextDoesNotAllowOldMessageOrQuestionToAuthorizeCurrentAnswer() {
        var interpreter = new DeepSeekOutlineIntentInterpreter(new FakeClient(VALID));
        for (String raw : List.of(
                VALID.replace("user:42", "user:40").replace("采用第3版", "采用之前想再确认一下"),
                VALID.replace("采用第3版", "现在采用第3版吗？"),
                VALID.replace("采用第3版", "采用之前想再确认一下"))) {
            assertThrows(OutlineModelOutputException.class,
                    () -> interpreter.parse(clarifiedInput(), raw));
        }
    }

    private static OutlineRoutingInput clarifiedInput() {
        return new OutlineRoutingInput("大纲全文", 3, List.of(2, 3), "user:42", "好", List.of(),
                new OutlineClarificationContext("q-1", "outline:3", "user:40",
                        "采用之前想再确认一下", "现在采用第3版吗？", "MISSING_CONTEXT", null));
    }

    @ParameterizedTest
    @MethodSource("invalidOutputs")
    void rejectsInvalidStructureAndEvidenceInsteadOfReportingSemanticAmbiguity(String raw) {
        var interpreter = new DeepSeekOutlineIntentInterpreter(new FakeClient(raw));
        var error = assertThrows(OutlineModelOutputException.class, () -> interpreter.interpret(input()));
        assertFalse(error.getMessage().contains("采用第3版"));
    }

    static Stream<String> invalidOutputs() {
        return Stream.of(
                null, "", "不是JSON", "[]", "null", "```json\n" + VALID + "\n```", VALID + "{}",
                VALID.replace("0.94", "\"0.94\""), VALID.replace("0.94", "true"),
                VALID.replace("0.94", "1.1"), VALID.replace("0.94", "-0.1"),
                VALID.replace("0.94", "1e999"),
                VALID.replace("outline-routing-v2", "outline-routing-v3"),
                VALID.replace("UNDERSTOOD", "EXECUTE_NOW"),
                VALID.replace("ACCEPT_OUTLINE", "DELETE_ALL_WORKS"),
                VALID.replace("outline:3", "outline:99"),
                VALID.replace("\"targetRef\":\"outline:3\"", "\"targetRef\":null"),
                VALID.replace("user:42", "assistant:41"),
                VALID.replace("user:42", "user:41"),
                VALID.replace("采用第3版", "作者从未说过的授权"),
                VALID.replace("采用第3版", ""),
                VALID.replace("采用第3版", "字".repeat(2001)),
                VALID.replace("\"revisionRequest\":null,", ""),
                VALID.replace("\"revisionRequest\":null", "\"revisionRequest\":\"擅自修改\""),
                VALID.replace("ACCEPT_OUTLINE", "REQUEST_OUTLINE_REVISION"),
                VALID.replace("ACCEPT_OUTLINE", "UNKNOWN"),
                VALID.replace("SINGLE", "UNRESOLVED"),
                VALID.replace("UNDERSTOOD", "AMBIGUOUS"),
                VALID.replace("UNDERSTOOD", "OUT_OF_SCOPE"),
                VALID.replace("\"confidence\":0.94", "\"confidence\":0.94,\"action\":\"ADOPT\""),
                VALID.replace("\"confidence\":0.94", "\"confidence\":0.94,\"confidence\":0.1"),
                VALID.replace("\"targetRef\":\"outline:3\"", "\"targetRef\":\"outline:3\",\"permission\":true"),
                VALID.replace("\"quote\":\"采用第3版\"", "\"quote\":\"采用第3版\",\"trusted\":true"),
                "x".repeat(32769),
                "{\"intent\":\"ADOPT\",\"confidence\":0.99,\"evidence\":\"采用第3版\"}"
        );
    }

    @Test
    void keepsModelTransportFailureSeparateFromInvalidOutput() {
        FakeClient client = new FakeClient(VALID) {
            @Override public String chat(String prompt, List<ChatMessage> messages) throws IOException {
                throw new IOException("controlled transport failure");
            }
        };
        assertThrows(ModelCallException.class,
                () -> new DeepSeekOutlineIntentInterpreter(client).interpret(input()));
    }

    @Test
    void restoresThreadInterruptInsteadOfReturningUnclear() {
        FakeClient client = new FakeClient(VALID) {
            @Override public String chat(String prompt, List<ChatMessage> messages) throws InterruptedException {
                throw new InterruptedException("controlled interrupt");
            }
        };
        try {
            assertThrows(ModelCallException.class,
                    () -> new DeepSeekOutlineIntentInterpreter(client).interpret(input()));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void understandingCopiesListsAndLegacyProjectionDoesNotFlattenCompoundIntent() {
        String raw = VALID.replace("SINGLE", "CONDITIONAL");
        var result = new DeepSeekOutlineIntentInterpreter(new FakeClient(raw)).interpret(input());
        assertEquals("UNCLEAR", result.legacyView().intent().name());
        assertThrows(UnsupportedOperationException.class, () -> result.intents().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.intents().get(0).evidence().clear());
    }

    @Test
    void rejectsEmptyAndOversizedIntentAndEvidenceLists() {
        ObjectMapper mapper = new ObjectMapper();
        var base = mapper.readTree(VALID);
        String intent = base.get("intents").get(0).toString();
        String evidence = base.get("intents").get(0).get("evidence").get(0).toString();
        var interpreter = new DeepSeekOutlineIntentInterpreter(new FakeClient(VALID));
        String rawIntents = base.get("intents").toString();
        String rawEvidence = base.get("intents").get(0).get("evidence").toString();
        for (String raw : List.of(
                base.toString().replace(rawIntents, "[]"),
                base.toString().replace(rawIntents, "[" + String.join(",", java.util.Collections.nCopies(6, intent)) + "]"),
                base.toString().replace(rawEvidence, "[]"),
                base.toString().replace(rawEvidence, "[" + String.join(",", java.util.Collections.nCopies(4, evidence)) + "]"))) {
            assertNotEquals(base.toString(), raw, "故障样本必须实际改变 JSON");
            assertThrows(OutlineModelOutputException.class, () -> interpreter.parse(input(), raw));
        }
    }

    @Test
    void rejectsRevisionRequestOverLengthLimit() {
        String raw = VALID.replace("ACCEPT_OUTLINE", "REQUEST_OUTLINE_REVISION")
                .replace("\"revisionRequest\":null", "\"revisionRequest\":\"" + "字".repeat(4001) + "\"");
        assertThrows(OutlineModelOutputException.class,
                () -> new DeepSeekOutlineIntentInterpreter(new FakeClient(raw)).interpret(input()));
    }

    private static OutlineRoutingInput input() {
        return new OutlineRoutingInput("大纲全文", 3, List.of(2, 3), "user:42", "请采用第3版",
                List.of(new ChatMessage("assistant", "这里是前文，不是当前作者的写入证据")));
    }

    private static class FakeClient extends DeepSeekClient {
        private final String answer;
        private List<ChatMessage> messages;
        private String system;
        FakeClient(String answer) { super("fake", 1000); this.answer = answer; }
        @Override public String chat(String prompt, List<ChatMessage> messages) throws IOException, InterruptedException {
            this.system = prompt;
            this.messages = List.copyOf(messages);
            return answer;
        }
    }
}
