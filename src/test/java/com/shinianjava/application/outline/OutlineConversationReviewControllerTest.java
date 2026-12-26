package com.shinianjava.application.outline;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.snapshot.WritingSnapshotStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;

class OutlineConversationReviewControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private WorkService workService;
    private WorkConversationService conversationService;
    private OutlineVersionService versionService;
    private Work work;
    private Conversation conversation;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        workService = new WorkService();
        conversationService = new WorkConversationService(workService);
        work = workService.create("HTTP 大纲审阅测试");
        conversation = conversationService.create(work.id());
        versionService = new OutlineVersionService(
                workService, new WritingSnapshotService(new MemoryStore()));
        OutlineIntentClassifier classifier = (currentOutline, userMessage) ->
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, userMessage, "");
        OutlineReviewService reviewService = new OutlineReviewService(
                classifier, new OutlineAdoptionPolicy(0.8), versionService);
        mvc = MockMvcBuilders.standaloneSetup(
                new OutlineConversationReviewController(new OutlineConversationReviewService(
                        conversationService, versionService, reviewService,
                        new WorkRequirementService(conversationService, workService)))).build();
    }

    @Test
    void reviewsLatestAuthorMessageThroughHttp() throws Exception {
        versionService.createPending(work.id(), "待审大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "确认采用当前大纲");

        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetOutlineVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceMessageIndex").value(0))
                .andExpect(jsonPath("$.userMessage").value("确认采用当前大纲"))
                .andExpect(jsonPath("$.review.decision.action").value("ADOPT"))
                .andExpect(jsonPath("$.review.changedVersion.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.nextStep.setupUrl").value("/works/" + work.id()
                        + "/conversations/" + conversation.id() + "/publication-setup"))
                .andExpect(jsonPath("$.nextStep.experienceUrl").value("/publication-setup.html?workId="
                        + work.id() + "&conversationId=" + conversation.id()));
    }

    @Test
    void optionalCompleteRevisionDraftIsAcceptedByApplicationLayer() throws Exception {
        versionService.createPending(work.id(), "第一版大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "请修改第二幕");

        // 这个 Controller 测试固定采用分类器，专门验证 HTTP 是否传递完整修订稿。
        OutlineIntentClassifier revisionClassifier = (currentOutline, userMessage) ->
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.95, userMessage, "请修改第二幕");
        OutlineReviewService revisionReview = new OutlineReviewService(
                revisionClassifier, new OutlineAdoptionPolicy(0.8), versionService);
        mvc = MockMvcBuilders.standaloneSetup(
                new OutlineConversationReviewController(
                        new OutlineConversationReviewService(
                                conversationService, versionService, revisionReview,
                                new WorkRequirementService(conversationService, workService))))
                .build();

        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(
                                new ReviewOutlineConversationRequest(1, "第二版完整大纲"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.changedVersion.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.review.changedVersion.content").value("第二版完整大纲"))
                .andExpect(jsonPath("$.nextStep").isEmpty());
    }

    @Test
    void noAuthorMessageReturnsBadRequest() throws Exception {
        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetOutlineVersion\":1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reviewWithoutRequestBodyCannotSelectTargetAutomatically() throws Exception {
        versionService.createPending(work.id(), "待审大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "采用当前大纲");

        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id()))
                .andExpect(status().isBadRequest());
        assertNull(versionService.getCurrentAccepted(work.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"targetOutlineVersion\":null}",
            "{\"targetOutlineVersion\":0}", "{\"targetOutlineVersion\":-1}"})
    void targetVersionMustBePresentAndPositive(String body) throws Exception {
        versionService.createPending(work.id(), "待审大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "采用当前大纲");

        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        assertNull(versionService.getCurrentAccepted(work.id()));
    }

    @Test
    void oldVersionCannotAdoptNewerVersionEvenWhenContentsAreIdentical() throws Exception {
        versionService.createPending(work.id(), "相同内容", 0);
        versionService.createPending(work.id(), "相同内容", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "采用当前大纲");

        mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                        work.id(), conversation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetOutlineVersion\":1}"))
                .andExpect(status().isConflict());
        assertNull(versionService.getCurrentAccepted(work.id()));
        assertEquals(2, versionService.getLatestPending(work.id()).version());
    }

    private static final class MemoryStore implements WritingSnapshotStore {
        private WritingSnapshot snapshot = new WritingSnapshot(
                new StoryDate(Map.of(), Map.of()), Map.of());

        @Override
        public WritingSnapshot load() {
            return snapshot;
        }

        @Override
        public void save(WritingSnapshot snapshot) {
            this.snapshot = snapshot;
        }
    }
}
