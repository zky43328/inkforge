package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.DeepSeekOutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

class OutlineMultipleTargetsHttpTest {
    private static final String ORIGINAL = "第一版的开头和第二版的结局都要修改。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final MemoryStore store = new MemoryStore();
    private final FixedClient client = new FixedClient();
    private Work work;
    private Conversation conversation;
    private WorkConversationService conversations;
    private OutlineVersionService versions;
    private OutlineConversationReviewService application;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        var works = new WorkService();
        work = works.create("多目标诉求");
        conversations = new WorkConversationService(works);
        conversation = conversations.create(work.id());
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work.id(), "第一版", 0);
        versions.createPending(work.id(), "第二版", 0);
        var review = new OutlineReviewService(new DeepSeekOutlineIntentInterpreter(client),
                new OutlineRoutingPolicy(.8), versions);
        application = new OutlineConversationReviewService(conversations, versions, review,
                new WorkRequirementService(conversations, works));
        mvc = MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(application))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        conversations.addUserMessage(work.id(), conversation.id(), ORIGINAL);
        try (var raw = getClass().getResourceAsStream("/outline-routing-multiple-targets-d11a.json")) {
            assertNotNull(raw);
            client.answer = new String(raw.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void recordedOmissionStillShowsFullAuthorRequestWithoutInventingMissingIntentOrSavingDraft() throws Exception {
        int saves = store.saves;
        var history = versions.getHistory(work.id());
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review", work.id(), conversation.id())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request("d11a", 0, null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"))
                .andExpect(jsonPath("$.review.decision.message", containsString(ORIGINAL)))
                .andExpect(jsonPath("$.clarification.question", containsString(ORIGINAL)))
                .andExpect(jsonPath("$.clarification.originalUserMessage").value(ORIGINAL))
                .andExpect(jsonPath("$.review.understanding.intents.length()").value(1))
                .andExpect(jsonPath("$.review.understanding.intents[0].targetRef").value("outline:2"))
                .andExpect(jsonPath("$.review.changedVersion").doesNotExist());
        assertEquals(saves, store.saves);
        assertEquals(history, versions.getHistory(work.id()));
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test
    void completeTwoTargetUnderstandingRemainsTwoTargetsInHttpResponse() throws Exception {
        client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(new Intent(Type.REQUEST_OUTLINE_REVISION, "outline:1",
                                List.of(new Evidence("user:0", "第一版的开头"))),
                        new Intent(Type.REQUEST_OUTLINE_REVISION, "outline:2",
                                List.of(new Evidence("user:0", "第二版的结局")))),
                Relation.UNRESOLVED, "修改第一版开头和第二版结局；处理方式待确认",
                Ambiguity.MULTIPLE_TARGETS, .95));
        int saves = store.saves;
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review", work.id(), conversation.id())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request("complete", 0, null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"))
                .andExpect(jsonPath("$.clarification.question", containsString(ORIGINAL)))
                .andExpect(jsonPath("$.review.understanding.intents.length()").value(2))
                .andExpect(jsonPath("$.review.understanding.intents[0].targetRef").value("outline:1"))
                .andExpect(jsonPath("$.review.understanding.intents[1].targetRef").value("outline:2"));
        assertEquals(saves, store.saves);
    }

    @Test
    void laterMultipleTargetQuestionRetainsRootBeyondSixMessageWindow() {
        int saves = store.saves;
        var current = application.reviewIdentified(work.id(), conversation.id(), request("root", 0, null));
        for (int i = 1; i <= 7; i++) {
            String answer = "还没决定处理方式" + i;
            conversations.addUserMessage(work.id(), conversation.id(), answer);
            client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                    List.of(new Intent(Type.UNKNOWN, null, List.of(new Evidence("user:" + i, answer)))),
                    Relation.SINGLE, null, Ambiguity.MISSING_CONTEXT, .5));
            current = application.reviewIdentified(work.id(), conversation.id(), request("follow-" + i, i, current.clarification().id()));
        }
        String answer = "两处要求都保留，先确认处理方式";
        conversations.addUserMessage(work.id(), conversation.id(), answer);
        client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(new Intent(Type.UNKNOWN, null, List.of(new Evidence("user:8", answer)))),
                Relation.UNRESOLVED, null, Ambiguity.MULTIPLE_TARGETS, .5));
        var result = application.reviewIdentified(work.id(), conversation.id(), request("last", 8, current.clarification().id()));
        assertTrue(result.clarification().question().contains(ORIGINAL));
        assertTrue(result.clarification().question().contains(answer));
        assertEquals(ORIGINAL, result.clarification().originalUserMessage());
        var payload = mapper.readTree(client.lastInput);
        assertEquals(ORIGINAL, payload.get("clarification").get("originalUserMessage").asString());
        assertFalse(payload.get("previousMessages").toString().contains(ORIGINAL));
        assertEquals(saves, store.saves);
        assertEquals(2, versions.getHistory(work.id()).size());
    }

    @Test
    void explicitWithdrawalOfFirstTargetAllowsOnlyPendingRevisionOfSelectedSecondTarget() {
        var first = application.reviewIdentified(work.id(), conversation.id(), request("root", 0, null));
        String answer = "只改第二版结局，第一版保持原样";
        conversations.addUserMessage(work.id(), conversation.id(), answer);
        client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(new Intent(Type.REQUEST_OUTLINE_REVISION, "outline:2", List.of(new Evidence("user:1", answer)))),
                Relation.SINGLE, "只改第二版结局；第一版保持原样；仅待审", null, .95));
        int saves = store.saves;
        var result = application.reviewIdentified(work.id(), conversation.id(), request("single", 1, first.clarification().id()));
        assertEquals(OutlineAdoptionAction.REVISE, result.review().decision().action());
        assertEquals(3, result.review().changedVersion().version());
        assertEquals(OutlineVersionStatus.PENDING_REVIEW, result.review().changedVersion().status());
        assertEquals("第一版", versions.getHistory(work.id()).get(0).content());
        assertEquals(saves + 1, store.saves);
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    private ReviewOutlineConversationRequest request(String operation, int source, String question) {
        return new ReviewOutlineConversationRequest(2, "完整待审稿", operation, source, question);
    }
    private static class FixedClient extends DeepSeekClient {
        String answer, lastInput;
        FixedClient() { super("offline-fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) {
            lastInput = messages.get(0).content(); return answer;
        }
    }
    private static class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        int saves;
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot next) { saved = next; saves++; }
    }
}
