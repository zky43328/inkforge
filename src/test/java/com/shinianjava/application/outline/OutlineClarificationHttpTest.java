package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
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

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OutlineClarificationHttpTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger calls = new AtomicInteger();
    private Work work;
    private Conversation conversation;
    private WorkService works;
    private WorkConversationService conversations;
    private WorkRequirementService requirements;
    private OutlineVersionService versions;
    private MockMvc mvc;
    private boolean ambiguousReply;

    @BeforeEach
    void setup() throws Exception {
        works = new WorkService();
        work = works.create("HTTP 澄清");
        conversations = new WorkConversationService(works);
        conversation = conversations.create(work.id());
        requirements = new WorkRequirementService(conversations, works);
        var store = new WritingSnapshotStore() {
            @Override public WritingSnapshot load() { return new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of()); }
            @Override public void save(WritingSnapshot snapshot) {}
        };
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work.id(), "第一版", 0);
        conversations.addUserMessage(work.id(), conversation.id(), "先修改第二幕，再给我看");
        OutlineIntentInterpreter interpreter = input -> {
            calls.incrementAndGet();
            Type type = input.clarification() == null ? Type.REQUEST_OUTLINE_REVISION : Type.ACCEPT_OUTLINE;
            if (ambiguousReply) {
                return new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                        List.of(new Intent(Type.UNKNOWN, null, List.of(new Evidence(input.messageRef(), input.userMessage())))),
                        Relation.SINGLE, null, Ambiguity.MISSING_CONTEXT, 0.9);
            }
            return new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                    List.of(new Intent(type, input.targetRef(), List.of(new Evidence(input.messageRef(), input.userMessage())))),
                    input.clarification() == null ? Relation.SEQUENTIAL : Relation.SINGLE,
                    type == Type.REQUEST_OUTLINE_REVISION ? "修改第二幕" : null, null, 0.99);
        };
        configure(new OutlineReviewService(interpreter, new OutlineRoutingPolicy(0.8), versions));
    }

    @Test
    void returnsQuestionAndOperationIdAndReplaysWithoutCallingModel() throws Exception {
        String body = "{\"targetOutlineVersion\":1,\"operationId\":\"op-1\",\"sourceMessageIndex\":0}";
        var first = mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operationId").value("op-1"))
                .andExpect(jsonPath("$.clarification.status").value("WAITING"))
                .andExpect(jsonPath("$.clarification.targetOutlineVersion").value(1))
                .andReturn().getResponse().getContentAsString();
        var repeated = mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(first, repeated);
        assertEquals(1, calls.get());
    }

    @Test
    void queryCancelAndLateReplyUseSameQuestionIdentity() throws Exception {
        String id = questionId();
        mvc.perform(get(questionPath(id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
        mvc.perform(post(questionPath(id) + "/cancel")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post(questionPath(id) + "/cancel")).andExpect(status().isOk());
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                new ReviewOutlineConversationRequest(1, null, "answer-1", 1, id))))
                .andExpect(status().isConflict());
        assertEquals(1, calls.get());
    }

    @Test
    void adoptedIdentifiedResultAndItsReplayProvideFreshQueryNavigation() throws Exception {
        String id = questionId();
        conversations.addUserMessage(work.id(), conversation.id(), "采用第一版大纲");
        String body = mapper.writeValueAsString(new ReviewOutlineConversationRequest(1, null, "adopt-answer", 1, id));
        var first = mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.review.decision.action").value("ADOPT"))
                .andExpect(jsonPath("$.nextStep.setupUrl").value(reviewPath().replace("outline-review", "publication-setup")))
                .andExpect(jsonPath("$.nextStep.experienceUrl").value("/publication-setup.html?workId="
                        + work.id() + "&conversationId=" + conversation.id()))
                .andReturn().getResponse().getContentAsString();
        versions.createPending(work.id(), "新稿", 1); versions.accept(work.id(), 2);
        var replay = mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(first, replay);
        assertEquals(2, versions.getCurrentAccepted(work.id()).version());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"targetOutlineVersion\":1,\"operationId\":\"op\"}",
            "{\"targetOutlineVersion\":1,\"sourceMessageIndex\":0}",
            "{\"operationId\":\"op\",\"sourceMessageIndex\":0}",
            "{\"targetOutlineVersion\":1,\"operationId\":\"\",\"sourceMessageIndex\":0}",
            "{\"targetOutlineVersion\":1,\"operationId\":\"op\",\"sourceMessageIndex\":-1}",
            "{\"targetOutlineVersion\":1,\"operationId\":\"op\",\"sourceMessageIndex\":0,\"clarificationId\":\"\"}"
    })
    void partialOrInvalidIdentityReturns400BeforeModel(String body) throws Exception {
        mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        assertEquals(0, calls.get());
    }

    @Test
    void nonExistentQuestionReturns404BeforeModel() throws Exception {
        mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(
                "{\"targetOutlineVersion\":1,\"operationId\":\"op\",\"sourceMessageIndex\":0,\"clarificationId\":\"unknown\"}"))
                .andExpect(status().isNotFound());
        assertEquals(0, calls.get());
    }

    @Test
    void identityCannotBypassWorkConversationOwnership() throws Exception {
        var other = works.create("其他作品");
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review", other.id(), conversation.id())
                .contentType(MediaType.APPLICATION_JSON).content(
                        "{\"targetOutlineVersion\":1,\"operationId\":\"op\",\"sourceMessageIndex\":0}"))
                .andExpect(status().isForbidden());
        assertEquals(0, calls.get());
    }

    @Test
    void legacyConfigurationRejectsIdentifiedPathButOldBodyRemainsSupported() throws Exception {
        configure(new OutlineReviewService((outline, message) ->
                new com.shinianjava.agent.routing.outline.model.OutlineIntentClassification(
                        com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent.UNCLEAR, 0.5, message, ""),
                new OutlineAdoptionPolicy(0.8), versions));
        mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(
                "{\"targetOutlineVersion\":1,\"operationId\":\"op\",\"sourceMessageIndex\":0}"))
                .andExpect(status().isConflict());
        mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content("{\"targetOutlineVersion\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"));
    }

    @Test
    void twoOptionAnswerStillAmbiguousReturnsFollowupInsteadOfAutomaticAdoption() throws Exception {
        String id = questionId();
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        ambiguousReply = true;
        mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                new ReviewOutlineConversationRequest(1, null, "answer-1", 1, id))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"))
                .andExpect(jsonPath("$.clarification.status").value("WAITING"));
        assertNull(versions.getCurrentAccepted(work.id()));
        assertEquals(1, versions.getHistory(work.id()).size());
    }

    private void configure(OutlineReviewService review) {
        mvc = MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(
                new OutlineConversationReviewService(conversations, versions, review, requirements)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    private String questionId() throws Exception {
        var response = mvc.perform(post(reviewPath()).contentType(MediaType.APPLICATION_JSON).content(
                "{\"targetOutlineVersion\":1,\"operationId\":\"op-1\",\"sourceMessageIndex\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(response).get("clarification").get("id").asText();
    }
    private String reviewPath() {
        return "/works/" + work.id() + "/conversations/" + conversation.id() + "/outline-review";
    }
    private String questionPath(String id) {
        return "/works/" + work.id() + "/conversations/" + conversation.id() + "/outline-clarifications/" + id;
    }
}
