package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.DeepSeekOutlineIntentInterpreter;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 使用真实 D27a 模型输出，经解析、路由、澄清和版本服务验证无写入行为。 */
class OutlineIncompleteRevisionHttpTest {
    private static final String ORIGINAL = "我要改结局，还想问为何哥哥失踪，先做哪件我没决定。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final MemoryStore store = new MemoryStore();
    private final FakeClient client = new FakeClient();
    private Work work;
    private Conversation conversation;
    private WorkConversationService conversations;
    private OutlineVersionService versions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        var works = new WorkService();
        work = works.create("不完整修订要求");
        conversations = new WorkConversationService(works);
        conversation = conversations.create(work.id());
        var requirements = new WorkRequirementService(conversations, works);
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work.id(), "第一版", 0);
        versions.createPending(work.id(), "第二版", 0);
        var review = new OutlineReviewService(new DeepSeekOutlineIntentInterpreter(client),
                new OutlineRoutingPolicy(0.8), versions);
        var application = new OutlineConversationReviewService(conversations, versions, review, requirements);
        mvc = MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(application))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        conversations.addUserMessage(work.id(), conversation.id(), ORIGINAL);
        try (var fixture = getClass().getResourceAsStream("/outline-routing-incomplete-revision-d27a.json")) {
            assertNotNull(fixture);
            client.answer = new String(fixture.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void recordedIncompleteRevisionAsksWithoutSavingSuppliedDraft() throws Exception {
        var before = store.saved;
        var history = versions.getHistory(work.id());
        int saves = store.saves;
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(new ReviewOutlineConversationRequest(
                        2, "调用方提交的完整修订稿也不能保存", "d27a-1", 0, null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"))
                .andExpect(jsonPath("$.review.decision.reasonCode").value("UNSPECIFIED"))
                .andExpect(jsonPath("$.review.changedVersion").doesNotExist())
                .andExpect(jsonPath("$.clarification.status").value("WAITING"))
                .andExpect(jsonPath("$.clarification.targetOutlineVersion").value(2))
                .andExpect(jsonPath("$.clarification.originalUserMessage").value(ORIGINAL))
                .andExpect(jsonPath("$.clarification.revisionRequest").doesNotExist());
        assertSame(before, store.saved);
        assertEquals(saves, store.saves);
        assertEquals(history, versions.getHistory(work.id()));
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test
    void clearFollowupCreatesPendingOnlyAfterClarificationAndKeepsOriginalContext() throws Exception {
        var first = mapper.readTree(mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(new ReviewOutlineConversationRequest(
                        2, null, "ask-1", 0, null))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        String questionId = first.get("clarification").get("id").asText();
        conversations.addUserMessage(work.id(), conversation.id(), "先改结局，让兄妹和解；先不讨论原因，也不采用");
        client.answer = """
                {"schemaVersion":"outline-routing-v2","status":"UNDERSTOOD",
                 "intents":[{"type":"REQUEST_OUTLINE_REVISION","targetRef":"outline:2",
                 "evidence":[{"messageRef":"user:1","quote":"先改结局，让兄妹和解；先不讨论原因，也不采用"}]}],
                 "relation":"SINGLE","revisionRequest":"结局改为兄妹和解；先不讨论原因，仅生成待审稿，不采用",
                 "ambiguityCode":null,"confidence":0.95}
                """;
        int saves = store.saves;
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(new ReviewOutlineConversationRequest(
                        2, "第三版完整大纲：兄妹和解", "answer-1", 1, questionId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clarification.status").value("RESOLVED"))
                .andExpect(jsonPath("$.review.changedVersion.version").value(3))
                .andExpect(jsonPath("$.review.changedVersion.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.review.changedVersion.content").value("第三版完整大纲：兄妹和解"));
        assertEquals(saves + 1, store.saves);
        assertNull(versions.getCurrentAccepted(work.id()));
        var context = mapper.readTree(client.lastInput).get("clarification");
        assertEquals(questionId, context.get("id").asText());
        assertEquals(ORIGINAL, context.get("originalUserMessage").asText());
        assertTrue(context.get("revisionRequest").isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"understood", "blank", "oversized", "missing-field", "missing-target", "foreign-evidence"})
    void incompleteRevisionDoesNotRelaxExecutableRequirementsOrSourceValidation(String fault) throws Exception {
        var root = (tools.jackson.databind.node.ObjectNode) mapper.readTree(client.answer);
        switch (fault) {
            case "understood" -> {
                root.put("status", "UNDERSTOOD");
                root.put("relation", "SINGLE");
                root.putNull("ambiguityCode");
                ((tools.jackson.databind.node.ArrayNode) root.get("intents")).remove(1);
            }
            case "blank" -> root.put("revisionRequest", " ");
            case "oversized" -> root.put("revisionRequest", "字".repeat(4001));
            case "missing-field" -> root.remove("revisionRequest");
            case "missing-target" -> ((tools.jackson.databind.node.ObjectNode) root.get("intents").get(0)).putNull("targetRef");
            case "foreign-evidence" -> ((tools.jackson.databind.node.ObjectNode) root.get("intents").get(0)
                    .get("evidence").get(0)).put("messageRef", "assistant:0");
        }
        client.answer = root.toString();
        int saves = store.saves;
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(new ReviewOutlineConversationRequest(
                        2, "不能保存的稿件", "invalid-1", 0, null))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("MODEL_OUTPUT_INVALID"));
        assertEquals(saves, store.saves);
        assertEquals(2, versions.getHistory(work.id()).size());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    private static final class FakeClient extends DeepSeekClient {
        String answer;
        String lastInput;
        FakeClient() { super("fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) {
            lastInput = messages.get(0).content();
            return answer;
        }
    }

    private static final class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        int saves;
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot next) { saved = next; saves++; }
    }
}
