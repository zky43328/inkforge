package com.shinianjava.application.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineAdoptionIntentDetector;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.writing.snapshot.WritingSnapshotStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutlineConversationReviewServiceTest {

    private WorkService workService;
    private WorkConversationService conversationService;
    private OutlineVersionService versionService;
    private WorkRequirementService requirementService;
    private Work work;
    private Conversation conversation;

    @BeforeEach
    void setUp() {
        workService = new WorkService();
        conversationService = new WorkConversationService(workService);
        requirementService = new WorkRequirementService(conversationService, workService);
        work = workService.create("关于失忆邮递员的悬疑短篇");
        conversation = conversationService.create(work.id());
        try {
            versionService = new OutlineVersionService(
                    workService, new WritingSnapshotService(new MemoryStore()));
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void usesLatestAuthorMessageAndAcceptsPendingOutline() {
        OutlineVersion pending = versionService.createPending(work.id(), "待审大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "先看看这个大纲");
        conversationService.addAssistantMessage(
                work.id(), conversation.id(), 1, "请告诉我是否采用。");
        conversationService.addUserMessage(work.id(), conversation.id(), "确认采用当前大纲");

        OutlineConversationReviewService service = serviceWith(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "确认采用当前大纲", ""));

        OutlineConversationReviewResult result = service.review(
                work.id(), conversation.id(), 1, null);

        assertEquals(2, result.sourceMessageIndex());
        assertEquals("确认采用当前大纲", result.userMessage());
        assertEquals("待审大纲", result.currentOutline());
        assertEquals(OutlineAdoptionAction.ADOPT, result.review().decision().action());
        assertEquals(OutlineVersionStatus.ACCEPTED, result.review().changedVersion().status());
        assertEquals(pending.version(), result.review().changedVersion().version());
    }

    @Test
    void ruleClassifierIsConservativeAndLeavesPendingOutlineUnchanged() {
        versionService.createPending(work.id(), "待审大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "这个大纲可以吗？");

        OutlineConversationReviewService service = serviceWith(new OutlineAdoptionIntentDetector());

        OutlineConversationReviewResult result = service.review(
                work.id(), conversation.id(), 1, null);

        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION,
                result.review().decision().action());
        assertNull(result.review().changedVersion());
        assertEquals(OutlineVersionStatus.PENDING_REVIEW,
                versionService.getLatestPending(work.id()).status());
    }

    @Test
    void revisionRequiresCompleteDraftAndUsesLatestPendingAsCurrentOutline() {
        versionService.createPending(work.id(), "第一版大纲", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "第二幕节奏太快，改得压抑一些");

        OutlineConversationReviewService service = serviceWith(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.95, "第二幕节奏太快", "第二幕改得更压抑"));

        ResponseStatusException missingDraft = assertThrows(ResponseStatusException.class,
                () -> service.review(work.id(), conversation.id(), 1, " "));
        assertEquals(HttpStatus.BAD_REQUEST, missingDraft.getStatusCode());
        assertEquals(1, versionService.getHistory(work.id()).size());

        OutlineConversationReviewResult result = service.review(
                work.id(), conversation.id(), 1, "修订后的完整大纲");

        assertEquals("第一版大纲", result.currentOutline());
        assertEquals(OutlineVersionStatus.PENDING_REVIEW,
                result.review().changedVersion().status());
        assertEquals("修订后的完整大纲", result.review().changedVersion().content());
        assertEquals(0, result.review().changedVersion().sourceMessageIndex());
    }

    @Test
    void noAuthorMessageCannotStartOutlineReview() {
        OutlineConversationReviewService service = serviceWith(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "采用", ""));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.review(work.id(), conversation.id(), 1, null));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
    }

    @Test
    void wrongWorkCannotReadConversationMessages() {
        Work other = workService.create("另一个作品");
        OutlineConversationReviewService service = serviceWith(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "采用", ""));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.review(other.id(), conversation.id(), 1, null));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
    }

    @ParameterizedTest
    @EnumSource(value = OutlineAdoptionIntent.class, names = {"ADOPT", "REVISE"})
    void authorMessageDuringModelCallInvalidatesOriginalDecision(OutlineAdoptionIntent intent)
            throws Exception {
        assertConcurrentChangeRejected(intent, () -> conversationService.addUserMessage(
                work.id(), conversation.id(), "等一下，结尾还要调整"));
    }

    @ParameterizedTest
    @EnumSource(value = OutlineAdoptionIntent.class, names = {"ADOPT", "REVISE"})
    void assistantMessageDuringModelCallInvalidatesOriginalDecision(OutlineAdoptionIntent intent)
            throws Exception {
        assertConcurrentChangeRejected(intent, () -> conversationService.addAssistantMessage(
                work.id(), conversation.id(), 1, "补充一个说明"));
    }

    @ParameterizedTest
    @EnumSource(value = OutlineAdoptionIntent.class, names = {"ADOPT", "REVISE"})
    void requirementsDuringModelCallInvalidateOriginalDecision(OutlineAdoptionIntent intent)
            throws Exception {
        assertConcurrentChangeRejected(intent, () -> requirementService.confirm(
                work.id(), "ending", "保留悬念", conversation.id(), 0));
    }

    @ParameterizedTest
    @EnumSource(value = OutlineAdoptionIntent.class, names = {"ADOPT", "REVISE"})
    void newOutlineDuringModelCallInvalidatesOriginalDecision(OutlineAdoptionIntent intent)
            throws Exception {
        assertConcurrentChangeRejected(intent, () -> versionService.createPending(
                work.id(), "等待期间的新版本", 0), 2);
    }

    private void assertConcurrentChangeRejected(OutlineAdoptionIntent intent, Runnable change)
            throws Exception {
        assertConcurrentChangeRejected(intent, change, 1);
    }

    private void assertConcurrentChangeRejected(
            OutlineAdoptionIntent intent, Runnable change, int expectedHistorySize)
            throws Exception {
        versionService.createPending(work.id(), "模型读取的第一版", 0);
        conversationService.addUserMessage(work.id(), conversation.id(), "审阅这个大纲");
        CountDownLatch modelStarted = new CountDownLatch(1);
        CountDownLatch releaseModel = new CountDownLatch(1);
        OutlineConversationReviewService service = serviceWith((outline, message) -> {
            modelStarted.countDown();
            await(releaseModel);
            return new OutlineIntentClassification(intent, 0.99, message, "结尾更紧张");
        });
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<OutlineConversationReviewResult> review = executor.submit(
                    () -> service.review(work.id(), conversation.id(), 1, "旧依据上的修订"));
            assertTrue(modelStarted.await(5, TimeUnit.SECONDS), "模型调用应已开始");
            // 此操作必须在模型返回前完成，证明模型没有占用会话或要求锁。
            executor.submit(change).get(5, TimeUnit.SECONDS);
            releaseModel.countDown();

            ExecutionException error = assertThrows(ExecutionException.class,
                    () -> review.get(5, TimeUnit.SECONDS));
            ResponseStatusException conflict = assertInstanceOf(
                    ResponseStatusException.class, error.getCause());
            assertEquals(409, conflict.getStatusCode().value());
            assertNull(versionService.getCurrentAccepted(work.id()));
            assertEquals(expectedHistorySize, versionService.getHistory(work.id()).size());
            assertEquals(expectedHistorySize, versionService.getLatestPending(work.id()).version());
        } finally {
            releaseModel.countDown();
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("等待模型释放信号超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private OutlineConversationReviewService serviceWith(OutlineIntentClassifier classifier) {
        OutlineReviewService reviewService = new OutlineReviewService(
                classifier, new OutlineAdoptionPolicy(0.8), versionService);
        return new OutlineConversationReviewService(
                conversationService, versionService, reviewService, requirementService);
    }

    private OutlineConversationReviewService serviceWith(OutlineIntentClassification result) {
        return serviceWith(new FixedClassifier(result));
    }

    private static final class FixedClassifier implements OutlineIntentClassifier {
        private final OutlineIntentClassification result;

        private FixedClassifier(OutlineIntentClassification result) {
            this.result = result;
        }

        @Override
        public OutlineIntentClassification classify(String currentOutline, String userMessage) {
            return result;
        }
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
