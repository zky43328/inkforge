package com.shinianjava.application.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.snapshot.WritingSnapshotStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** 可控线程验证实际提交结果，不把模型建议或策略动作当成写入结果。 */
class OutlineReviewCommitConcurrencyTest {

    @ParameterizedTest
    @EnumSource(value = OutlineAdoptionIntent.class, names = {"ADOPT", "REVISE"})
    void twoDecisionsOnSameBasisAllowOnlyOneCommit(OutlineAdoptionIntent intent) throws Exception {
        Fixture fixture = new Fixture();
        CountDownLatch bothModelsStarted = new CountDownLatch(2);
        CountDownLatch releaseModels = new CountDownLatch(1);
        OutlineConversationReviewService service = fixture.service((outline, message) -> {
            bothModelsStarted.countDown();
            await(releaseModels);
            return classification(intent, message);
        });
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<OutlineConversationReviewResult> first = executor.submit(
                    () -> fixture.review(service));
            Future<OutlineConversationReviewResult> second = executor.submit(
                    () -> fixture.review(service));
            assertTrue(bothModelsStarted.await(5, TimeUnit.SECONDS));
            releaseModels.countDown();

            int successes = 0;
            int conflicts = 0;
            for (Future<OutlineConversationReviewResult> result : java.util.List.of(first, second)) {
                try {
                    assertNotNull(result.get(5, TimeUnit.SECONDS).review().changedVersion());
                    successes++;
                } catch (ExecutionException e) {
                    assertEquals(409, assertInstanceOf(ResponseStatusException.class,
                            e.getCause()).getStatusCode().value());
                    conflicts++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, conflicts);
            assertEquals(intent == OutlineAdoptionIntent.ADOPT ? 1 : 2,
                    fixture.versions.getHistory(fixture.work.id()).size());
            if (intent == OutlineAdoptionIntent.ADOPT) {
                assertEquals(1, fixture.versions.getCurrentAccepted(fixture.work.id()).version());
            } else {
                assertNull(fixture.versions.getCurrentAccepted(fixture.work.id()));
            }
        } finally {
            releaseModels.countDown();
            executor.shutdownNow();
        }
    }

    @ParameterizedTest
    @EnumSource(value = OutlineAdoptionIntent.class, names = {"ADOPT", "REVISE"})
    void saveFailureDoesNotPublishDecisionAndRetryCanCommit(OutlineAdoptionIntent intent)
            throws Exception {
        Fixture fixture = new Fixture();
        WritingSnapshot before = fixture.store.saved;
        fixture.store.fail = true;
        OutlineConversationReviewService service = fixture.service(
                (outline, message) -> classification(intent, message));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> fixture.review(service));

        assertEquals(500, error.getStatusCode().value());
        assertSame(before, fixture.store.saved);
        assertEquals(before.outlines().get(fixture.work.id()),
                fixture.versions.getHistory(fixture.work.id()));
        assertNull(fixture.versions.getCurrentAccepted(fixture.work.id()));
        fixture.store.fail = false;
        assertNotNull(fixture.review(service).review().changedVersion());
    }

    @Test
    void messageAndRequirementChecksRemainProtectedUntilSaveCompletes() throws Exception {
        Fixture fixture = new Fixture();
        fixture.store.block = true;
        OutlineConversationReviewService service = fixture.service(
                (outline, message) -> classification(OutlineAdoptionIntent.ADOPT, message));
        ExecutorService executor = Executors.newFixedThreadPool(3);
        CountDownLatch changesStarted = new CountDownLatch(2);
        try {
            Future<OutlineConversationReviewResult> review = executor.submit(
                    () -> fixture.review(service));
            assertTrue(fixture.store.saveEntered.await(5, TimeUnit.SECONDS));
            Future<?> messageChange = executor.submit(() -> {
                changesStarted.countDown();
                fixture.conversations.addUserMessage(
                        fixture.work.id(), fixture.conversation.id(), "保存之后的新意见");
            });
            Future<?> requirementChange = executor.submit(() -> {
                changesStarted.countDown();
                fixture.requirements.confirm(fixture.work.id(), "ending", "保留悬念",
                        fixture.conversation.id(), 0);
            });
            assertTrue(changesStarted.await(5, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> messageChange.get(100, TimeUnit.MILLISECONDS));
            assertThrows(TimeoutException.class, () -> requirementChange.get(100, TimeUnit.MILLISECONDS));
            fixture.store.releaseSave.countDown();

            assertEquals(OutlineVersionStatus.ACCEPTED,
                    review.get(5, TimeUnit.SECONDS).review().changedVersion().status());
            messageChange.get(5, TimeUnit.SECONDS);
            requirementChange.get(5, TimeUnit.SECONDS);
            assertEquals(2, fixture.conversations.getMessages(
                    fixture.work.id(), fixture.conversation.id()).size());
            assertEquals(1, fixture.requirements.getSnapshot(fixture.work.id()).version());
        } finally {
            fixture.store.releaseSave.countDown();
            executor.shutdownNow();
        }
    }

    private static OutlineIntentClassification classification(
            OutlineAdoptionIntent intent, String message) {
        return new OutlineIntentClassification(intent, 0.99, message, "结尾更紧张");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("等待测试信号超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static final class Fixture {
        final WorkService works = new WorkService();
        final Work work = works.create("提交保护测试");
        final WorkConversationService conversations = new WorkConversationService(works);
        final Conversation conversation = conversations.create(work.id());
        final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
        final ControlledStore store = new ControlledStore();
        final OutlineVersionService versions;

        Fixture() throws IOException {
            versions = new OutlineVersionService(works, new WritingSnapshotService(store));
            versions.createPending(work.id(), "第一版大纲", 0);
            conversations.addUserMessage(work.id(), conversation.id(), "审阅这个大纲");
        }

        OutlineConversationReviewService service(OutlineIntentClassifier classifier) {
            return new OutlineConversationReviewService(conversations, versions,
                    new OutlineReviewService(classifier, new OutlineAdoptionPolicy(0.8), versions),
                    requirements);
        }

        OutlineConversationReviewResult review(OutlineConversationReviewService service) {
            return service.review(work.id(), conversation.id(), 1, "完整修订稿");
        }
    }

    private static final class ControlledStore implements WritingSnapshotStore {
        volatile WritingSnapshot saved = new WritingSnapshot(
                new StoryDate(Map.of(), Map.of()), Map.of());
        volatile boolean fail;
        volatile boolean block;
        final CountDownLatch saveEntered = new CountDownLatch(1);
        final CountDownLatch releaseSave = new CountDownLatch(1);

        @Override
        public WritingSnapshot load() { return saved; }

        @Override
        public void save(WritingSnapshot snapshot) throws IOException {
            if (fail) throw new IOException("测试保存失败");
            if (block) {
                saveEntered.countDown();
                await(releaseSave);
            }
            saved = snapshot;
        }
    }
}
