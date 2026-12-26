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

import java.util.List;
import java.util.Map;
import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

class OutlineSemanticBoundaryHttpTest {
    private static final String CONDITIONAL = "如果解释能说服我再采用。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final MemoryStore store = new MemoryStore();
    private final FixedClient client = new FixedClient();
    private Work work;
    private Conversation conversation;
    private WorkConversationService conversations;
    private OutlineVersionService versions;
    private OutlineConversationReviewService application;
    private MockMvc mvc;

    @BeforeEach void setUp() throws Exception {
        var works = new WorkService();
        work = works.create("语义边界");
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
    }

    @Test void conditionalDiscussionRespondsWithoutAdoptingOrSavingSuppliedDraft() throws Exception {
        conversations.addUserMessage(work.id(), conversation.id(), CONDITIONAL);
        client.answer = mapper.writeValueAsString(conditionalUnderstanding(.95, Status.UNDERSTOOD, "outline:2"));
        int saves = store.saves;
        var history = versions.getHistory(work.id());
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review", work.id(), conversation.id())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request("discussion", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("RESPOND"))
                .andExpect(jsonPath("$.review.decision.reasonCode").value("DISCUSS_BEFORE_CONDITIONAL_ADOPTION"))
                .andExpect(jsonPath("$.review.understanding.intents.length()").value(2))
                .andExpect(jsonPath("$.review.understanding.relation").value("CONDITIONAL"))
                .andExpect(jsonPath("$.review.changedVersion").doesNotExist())
                .andExpect(jsonPath("$.clarification").doesNotExist());
        assertEquals(saves, store.saves);
        assertEquals(history, versions.getHistory(work.id()));
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void discussionExceptionCannotBypassConfidenceTargetOrAmbiguityChecks() {
        conversations.addUserMessage(work.id(), conversation.id(), CONDITIONAL);
        var inputs = List.of(
                conditionalUnderstanding(.5, Status.UNDERSTOOD, "outline:2"),
                conditionalUnderstanding(.95, Status.UNDERSTOOD, "outline:1"),
                conditionalUnderstanding(.95, Status.AMBIGUOUS, "outline:2"));
        int saves = store.saves;
        for (int i = 0; i < inputs.size(); i++) {
            // Each independent operation gets its own conversation; no stale-question reuse.
            var isolated = conversations.create(work.id());
            conversations.addUserMessage(work.id(), isolated.id(), CONDITIONAL);
            client.answer = mapper.writeValueAsString(inputs.get(i));
            var result = application.reviewIdentified(work.id(), isolated.id(), request("guard-"+i, 0));
            assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, result.review().decision().action());
            assertNull(result.review().changedVersion());
        }
        assertEquals(saves, store.saves);
        assertEquals(2, versions.getHistory(work.id()).size());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void revisionAmongConditionalTasksStillAsksAndDoesNotWrite() {
        String mixed = "先解释原因，如果结尾改好我再采用。";
        conversations.addUserMessage(work.id(), conversation.id(), mixed);
        client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(intent(Type.ASK_ABOUT_OUTLINE, "outline:2", "user:0", "先解释原因"),
                        intent(Type.ACCEPT_OUTLINE, "outline:2", "user:0", "再采用"),
                        intent(Type.REQUEST_OUTLINE_REVISION, "outline:2", "user:0", "结尾改好")),
                Relation.CONDITIONAL, "修改结尾，仅待审，不自动采用", null, .95));
        int saves = store.saves;
        var result = application.reviewIdentified(work.id(), conversation.id(), request("mixed", 0));
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, result.review().decision().action());
        assertEquals("CONDITIONAL_REQUEST", result.review().decision().reasonCode());
        assertEquals(saves, store.saves);
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void unclearQuotationEditQuestionPreservesExplicitRejectionAndOriginalRequest() throws Exception {
        String original = "我是在让角色说“采用第二版大纲”，我自己不采用。";
        conversations.addUserMessage(work.id(), conversation.id(), original);
        client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(Type.DEFER_OR_REJECT, "outline:2", "user:0", "我自己不采用"),
                        intent(Type.UNKNOWN, null, "user:0", "我是在让角色说“采用第二版大纲”")),
                Relation.UNRESOLVED, null, Ambiguity.UNSPECIFIED, .8));
        int saves = store.saves;
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review", work.id(), conversation.id())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request("quotation", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"))
                .andExpect(jsonPath("$.clarification.question", containsString("不采用")))
                .andExpect(jsonPath("$.clarification.question", containsString(original)))
                .andExpect(jsonPath("$.clarification.originalUserMessage").value(original))
                .andExpect(jsonPath("$.review.changedVersion").doesNotExist());
        assertEquals(saves, store.saves);
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void adoptionRequiresAnotherExplicitAuthorMessageAfterDiscussionRoute() {
        conversations.addUserMessage(work.id(), conversation.id(), CONDITIONAL);
        client.answer = mapper.writeValueAsString(conditionalUnderstanding(.95, Status.UNDERSTOOD, "outline:2"));
        int saves = store.saves;
        var first = application.reviewIdentified(work.id(), conversation.id(), request("first", 0));
        assertEquals(OutlineAdoptionAction.RESPOND, first.review().decision().action());
        assertEquals(saves, store.saves);
        assertNull(versions.getCurrentAccepted(work.id()));
        String explicit = "我明确采用正在看的第二版。";
        conversations.addUserMessage(work.id(), conversation.id(), explicit);
        client.answer = mapper.writeValueAsString(new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(intent(Type.ACCEPT_OUTLINE, "outline:2", "user:1", explicit)),
                Relation.SINGLE, null, null, .95));
        var second = application.reviewIdentified(work.id(), conversation.id(), request("adopt", 1));
        assertEquals(OutlineAdoptionAction.ADOPT, second.review().decision().action());
        assertEquals(2, versions.getCurrentAccepted(work.id()).version());
        assertEquals(saves + 1, store.saves);
    }

    private OutlineUnderstanding conditionalUnderstanding(double confidence, Status status, String target) {
        var intents = List.of(intent(Type.ASK_ABOUT_OUTLINE, target, "user:0", CONDITIONAL),
                intent(Type.ACCEPT_OUTLINE, "outline:2", "user:0", CONDITIONAL));
        return new OutlineUnderstanding(SCHEMA_VERSION, status, intents, Relation.CONDITIONAL,
                null,
                status == Status.AMBIGUOUS ? Ambiguity.CONDITION_UNMET : null, confidence);
    }
    private static Intent intent(Type type, String target, String messageRef, String quote) {
        return new Intent(type, target, List.of(new Evidence(messageRef, quote)));
    }
    private ReviewOutlineConversationRequest request(String operation, int source) {
        return new ReviewOutlineConversationRequest(2, "完整待审稿", operation, source, null);
    }
    private static class FixedClient extends DeepSeekClient {
        String answer;
        FixedClient() { super("offline-fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) { return answer; }
    }
    private static class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        int saves;
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot next) { saved = next; saves++; }
    }
}
