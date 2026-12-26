package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeepSeekOutlineIntentClassifierTest {

    @Test
    void parsesStructuredAdoptionJsonAndSendsBothInputs() {
        FakeClient client = new FakeClient("""
                {"intent":"ADOPT","confidence":0.94,
                 "evidence":"按这个大纲写","revisionRequest":""}
                """);
        DeepSeekOutlineIntentClassifier classifier = new DeepSeekOutlineIntentClassifier(client);

        OutlineIntentClassification result = classifier.classify(
                "当前大纲内容", "按这个大纲写");

        assertEquals(OutlineAdoptionIntent.ADOPT, result.intent());
        assertEquals(0.94, result.confidence());
        assertEquals("按这个大纲写", result.evidence());
        assertTrue(client.messages.get(0).content().contains("当前大纲内容"));
        assertTrue(client.messages.get(0).content().contains("作者最新消息"));
        assertEquals("按这个大纲写", client.messages.get(0).content().substring(
                client.messages.get(0).content().lastIndexOf('\n') + 1));
    }

    @Test
    void parsesRevisionJsonAndAllowsMarkdownFence() {
        FakeClient client = new FakeClient("""
                ```json
                {"intent":"REVISE","confidence":0.91,
                 "evidence":"第二幕节奏太快","revisionRequest":"改得更压抑"}
                ```
                """);
        OutlineIntentClassification result = new DeepSeekOutlineIntentClassifier(client)
                .classify("当前大纲", "第二幕节奏太快");

        assertEquals(OutlineAdoptionIntent.REVISE, result.intent());
        assertEquals("改得更压抑", result.revisionRequest());
    }

    @Test
    void invalidJsonFallsBackToLowConfidenceUnclear() {
        OutlineIntentClassification result = new DeepSeekOutlineIntentClassifier(
                new FakeClient("这不是 JSON"))
                .classify("当前大纲", "采用");

        assertEquals(OutlineAdoptionIntent.UNCLEAR, result.intent());
        assertEquals(0.0, result.confidence());
        assertEquals("", result.evidence());
    }

    @Test
    void missingRequiredFieldsFallsBackInsteadOfGuessing() {
        OutlineIntentClassification result = new DeepSeekOutlineIntentClassifier(
                new FakeClient("{\"intent\":\"ADOPT\",\"confidence\":0.99}"))
                .classify("当前大纲", "采用");

        assertEquals(OutlineAdoptionIntent.UNCLEAR, result.intent());
        assertEquals(0.0, result.confidence());
    }

    @Test
    void modelTransportFailureIsNotConvertedToAdoption() {
        FakeClient client = new FakeClient(null);
        client.failure = new ModelCallException("模型不可用");

        ModelCallException error = assertThrows(ModelCallException.class,
                () -> new DeepSeekOutlineIntentClassifier(client)
                        .classify("当前大纲", "采用"));

        assertEquals("模型不可用", error.getMessage());
    }

    private static final class FakeClient extends DeepSeekClient {
        private final String answer;
        private List<ChatMessage> messages;
        private RuntimeException failure;

        private FakeClient(String answer) {
            super("fake-model", 1000);
            this.answer = answer;
        }

        @Override
        public String chat(String systemPrompt, List<ChatMessage> messages)
                throws IOException, InterruptedException {
            if (failure != null) throw failure;
            this.messages = List.copyOf(messages);
            return answer;
        }
    }
}
