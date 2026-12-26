package com.shinianjava.application.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.writing.snapshot.WritingSnapshotStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

class OutlineReviewServiceTest {

    private Work work;
    private WorkService workService;
    private OutlineVersionService versionService;
    private OutlineAdoptionPolicy policy;

    @BeforeEach
    void setUp() {
        workService = new WorkService();
        work = workService.create("一个关于失忆邮递员的悬疑灵感");
        try {
            versionService = new OutlineVersionService(workService,
                    new WritingSnapshotService(new MemoryStore()));
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        policy = new OutlineAdoptionPolicy(0.8);
    }

    @Test
    void adoptionActionCallsVersionServiceAndAcceptsLatestPending() {
        OutlineVersion pending = versionService.createPending(work.id(), "待审大纲", 2);
        OutlineReviewService reviewService = new OutlineReviewService(
                new FixedClassifier(new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "按这个大纲写", "")),
                policy,
                versionService);

        OutlineReviewResult result = reviewService.review(
                work.id(), "待审大纲", "按这个大纲写", null, 2);

        assertEquals(pending.version(), result.changedVersion().version());
        assertEquals(OutlineVersionStatus.ACCEPTED, result.changedVersion().status());
        assertEquals(OutlineVersionStatus.ACCEPTED,
                versionService.getCurrentAccepted(work.id()).status());
    }

    @Test
    void revisionActionSavesGeneratedCompleteDraftAsPending() {
        OutlineReviewService reviewService = new OutlineReviewService(
                new FixedClassifier(new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.92, "第二幕节奏太快", "第二幕改得更压抑")),
                policy,
                versionService);

        OutlineReviewResult result = reviewService.review(
                work.id(), "当前大纲", "第二幕节奏太快，改得更压抑一些",
                "修订后的完整大纲", 4);

        assertEquals(OutlineVersionStatus.PENDING_REVIEW, result.changedVersion().status());
        assertEquals("修订后的完整大纲", result.changedVersion().content());
        assertNull(versionService.getCurrentAccepted(work.id()));
    }

    @Test
    void revisionFeedbackAloneCannotBeSavedAsAnOutline() {
        OutlineReviewService reviewService = new OutlineReviewService(
                new FixedClassifier(new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.92, "第二幕节奏太快", "第二幕改得更压抑")),
                policy,
                versionService);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> reviewService.review(
                        work.id(), "当前大纲", "第二幕节奏太快，改得更压抑一些",
                        "  ", 4));

        assertEquals(400, exception.getStatusCode().value());
        assertEquals(0, versionService.getHistory(work.id()).size());
    }

    @Test
    void unclearActionDoesNotChangeVersionState() {
        versionService.createPending(work.id(), "待审大纲", 1);
        OutlineReviewService reviewService = new OutlineReviewService(
                new FixedClassifier(new OutlineIntentClassification(
                        OutlineAdoptionIntent.UNCLEAR, 0.99, "这个大纲可以吗？", "")),
                policy,
                versionService);

        OutlineReviewResult result = reviewService.review(
                work.id(), "待审大纲", "这个大纲可以吗？", null, 1);

        assertNull(result.changedVersion());
        assertEquals(OutlineVersionStatus.PENDING_REVIEW,
                versionService.getLatestPending(work.id()).status());
    }

    @Test
    void explicitAdoptionWithoutPendingDraftDoesNotChangeState() {
        OutlineReviewService reviewService = new OutlineReviewService(
                new FixedClassifier(new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "按这个大纲写", "")),
                policy,
                versionService);

        OutlineReviewResult result = reviewService.review(
                work.id(), "不存在待审稿", "按这个大纲写", null, 1);

        assertNull(result.changedVersion());
        assertEquals(0, versionService.getHistory(work.id()).size());
    }

    @Test
    void conflictingAdoptionAndRevisionDoesNotCreateDraft() {
        versionService.createPending(work.id(), "待审大纲", 0);
        OutlineReviewService reviewService = new OutlineReviewService(
                new FixedClassifier(new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.95,
                        "可以采用，但第二幕还得改", "第二幕改得更紧张")),
                policy,
                versionService);

        OutlineReviewResult result = reviewService.review(
                work.id(), "待审大纲", "可以采用，但第二幕还得改得更紧张",
                "不应该被保存的占位稿", 0);

        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, result.decision().action());
        assertNull(result.changedVersion());
        assertEquals(1, versionService.getHistory(work.id()).size());
    }

    @Test
    void modelDecisionCannotAdoptDraftCreatedAfterClassificationStarted() {
        versionService.createPending(work.id(), "模型看到的第一版", 0);
        OutlineIntentClassifier slowClassifier = (outline, message) -> {
            assertEquals("模型看到的第一版", outline);
            versionService.createPending(work.id(), "等待期间新增的第二版", 1);
            return new OutlineIntentClassification(
                    OutlineAdoptionIntent.ADOPT, 0.99, "采用当前大纲", "");
        };
        OutlineReviewService service = new OutlineReviewService(
                slowClassifier, policy, versionService);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.review(work.id(), "模型看到的第一版",
                        "采用当前大纲", null, 0));

        assertEquals(409, error.getStatusCode().value());
        assertNull(versionService.getCurrentAccepted(work.id()));
        assertEquals(2, versionService.getLatestPending(work.id()).version());
    }

    @Test
    void revisionCannotPublishAgainstOutlineChangedDuringClassification() {
        versionService.createPending(work.id(), "第一版", 0);
        OutlineReviewService service = new OutlineReviewService((outline, message) -> {
            versionService.createPending(work.id(), "作者新建的第二版", 1);
            return new OutlineIntentClassification(
                    OutlineAdoptionIntent.REVISE, 0.99, "修改结尾", "结尾更紧张");
        }, policy, versionService);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.review(work.id(), "第一版", "修改结尾", "基于旧稿的修订", 0));

        assertEquals(409, error.getStatusCode().value());
        assertEquals(2, versionService.getHistory(work.id()).size());
        assertEquals("作者新建的第二版", versionService.getLatestPending(work.id()).content());
    }

    @Test
    void staleOutlineContentCannotAuthorizeCurrentPendingVersion() {
        versionService.createPending(work.id(), "第一版", 0);
        versionService.createPending(work.id(), "第二版", 1);
        OutlineReviewService service = new OutlineReviewService((outline, message) -> {
            throw new AssertionError("过期目标应在调用模型前被拒绝");
        }, policy, versionService);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.review(work.id(), "第一版", "采用当前大纲", null, 0));

        assertEquals(409, error.getStatusCode().value());
        assertNull(versionService.getCurrentAccepted(work.id()));
    }

    @Test
    void changesInAnotherWorkDoNotInvalidateOriginalOutline() {
        versionService.createPending(work.id(), "第一版", 0);
        Work otherWork = workService.create("另一个作品");
        OutlineReviewService service = new OutlineReviewService((outline, message) -> {
            versionService.createPending(otherWork.id(), "另一作品的大纲", 0);
            return new OutlineIntentClassification(
                    OutlineAdoptionIntent.ADOPT, 0.99, "采用当前大纲", "");
        }, policy, versionService);

        OutlineReviewResult result = service.review(
                work.id(), "第一版", "采用当前大纲", null, 0);

        assertEquals(1, result.changedVersion().version());
        assertEquals(OutlineVersionStatus.ACCEPTED, result.changedVersion().status());
        assertEquals(1, versionService.getHistory(otherWork.id()).size());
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
