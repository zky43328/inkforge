package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlineClarificationWorkflowTest {
    private WorkService works;
    private Work work;
    private WorkConversationService conversations;
    private Conversation conversation;
    private WorkRequirementService requirements;
    private MemoryStore store;
    private OutlineVersionService versions;
    private OutlineConversationReviewService service;
    private final AtomicInteger calls = new AtomicInteger();
    private Function<OutlineRoutingInput, OutlineUnderstanding> behavior;

    @BeforeEach
    void setup() throws Exception {
        works = new WorkService();
        work = works.create("澄清闭环");
        conversations = new WorkConversationService(works);
        conversation = conversations.create(work.id());
        requirements = new WorkRequirementService(conversations, works);
        store = new MemoryStore();
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work.id(), "第一版大纲", 0);
        behavior = input -> understood(input, Type.REQUEST_OUTLINE_REVISION, Relation.SEQUENTIAL);
        service = newService(input -> { calls.incrementAndGet(); return behavior.apply(input); });
    }

    @Test
    void followupAnswerIncludesExactQuestionAndOriginalRequestThenResolvesOnce() {
        var first = askSequential();
        assertEquals("WAITING", first.clarification().status().name());
        assertEquals(1, versions.getHistory(work.id()).size());
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        behavior = input -> {
            assertNotNull(input.clarification());
            assertEquals(first.clarification().id(), input.clarification().id());
            assertEquals("先修改第二幕，再给我看", input.clarification().originalUserMessage());
            assertTrue(input.clarification().question().contains("待审修订稿"));
            assertEquals("outline:1", input.clarification().targetRef());
            return understood(input, Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE);
        };
        var reply = request("reply-1", 1, first.clarification().id(), "第二版完整大纲");
        var result = review(reply);
        assertEquals("RESOLVED", result.clarification().status().name());
        assertEquals(2, result.review().changedVersion().version());
        assertNull(versions.getCurrentAccepted(work.id()));
        assertEquals(result, review(reply));
        assertEquals(2, calls.get());
        assertEquals(2, versions.getHistory(work.id()).size());
    }

    @Test
    void newlyIncompleteRevisionClearsPriorRequestInsteadOfRevivingItInNextQuestion() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "先不改第二幕了，想改结局但还没想好");
        behavior = input -> new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(input, Type.REQUEST_OUTLINE_REVISION)), Relation.SINGLE,
                null, Ambiguity.UNSPECIFIED, 0.5);
        var next = review(request("incomplete-reply", 1, first.clarification().id(), "不能保存"));
        assertEquals("WAITING", next.clarification().status().name());
        assertEquals("先修改第二幕，再给我看", next.clarification().originalUserMessage());
        assertNull(next.clarification().revisionRequest());
        assertEquals("RESOLVED", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
        assertEquals(1, versions.getHistory(work.id()).size());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test
    void ambiguousReplyProducesNewQuestionAndResolvesPriorQuestion() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "再想想");
        behavior = input -> new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(input, Type.UNKNOWN)), Relation.SINGLE, null, Ambiguity.MISSING_CONTEXT, 0.5);
        var next = review(request("reply-1", 1, first.clarification().id(), null));
        assertNotEquals(first.clarification().id(), next.clarification().id());
        assertEquals("WAITING", next.clarification().status().name());
        assertEquals("RESOLVED", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
        assertEquals(1, versions.getHistory(work.id()).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"outline", "requirement", "intervening-message"})
    void oldQuestionCannotAuthorizeChangedContext(String change) {
        var first = askSequential();
        switch (change) {
            case "outline" -> versions.createPending(work.id(), "新大纲", 0);
            case "requirement" -> requirements.confirm(work.id(), "ending", "悬念", conversation.id(), 0);
            case "intervening-message" -> conversations.addUserMessage(work.id(), conversation.id(), "另一条新意见");
        }
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        var error = assertThrows(ResponseStatusException.class,
                () -> review(request("reply-1", change.equals("intervening-message") ? 2 : 1,
                        first.clarification().id(), "不能保存的稿件")));
        assertEquals(409, error.getStatusCode().value());
        assertEquals(1, calls.get());
        assertEquals("INVALIDATED", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test
    void repeatedClarificationKeepsOriginalRevisionBeyondLimitedMessageWindow() {
        var current = askSequential();
        for (int i = 1; i <= 7; i++) {
            conversations.addUserMessage(work.id(), conversation.id(), "再说明一下");
            behavior = input -> new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                    List.of(intent(input, Type.UNKNOWN)), Relation.SINGLE, null, Ambiguity.MISSING_CONTEXT, 0.5);
            current = review(request("clarify-" + i, i, current.clarification().id(), null));
        }
        conversations.addUserMessage(work.id(), conversation.id(), "先修订第二幕，不采用");
        behavior = input -> {
            assertEquals("user:0", input.clarification().originalMessageRef());
            assertEquals("先修改第二幕，再给我看", input.clarification().originalUserMessage());
            assertEquals("修改第二幕", input.clarification().revisionRequest());
            assertTrue(input.previousMessages().stream().noneMatch(m -> m.content().contains("再给我看")));
            return understood(input, Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE);
        };
        var result = review(request("final-answer", 8, current.clarification().id(), "完整修订稿"));
        assertEquals(2, result.review().changedVersion().version());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test
    void cancelIsIdempotentAndBlocksLateReplyWithoutModelCall() {
        var first = askSequential();
        var cancelled = service.cancelClarification(work.id(), conversation.id(), first.clarification().id());
        assertEquals("CANCELLED", cancelled.status().name());
        assertEquals(cancelled, service.cancelClarification(work.id(), conversation.id(), cancelled.id()));
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        assertStatus(409, () -> review(request("reply-1", 1, cancelled.id(), "不该保存")));
        assertEquals(1, calls.get());
    }

    @Test
    void questionFromOtherConversationCannotBeConsumed() {
        var first = askSequential();
        var other = conversations.create(work.id());
        conversations.addUserMessage(work.id(), other.id(), "好");
        assertStatus(404, () -> service.reviewIdentified(work.id(), other.id(),
                request("reply-other", 0, first.clarification().id(), "不该保存")));
        assertEquals(1, calls.get());
    }

    @Test
    void successfulOperationReplaysOriginalResultEvenAfterNewMessagesAndVersions() {
        conversations.addUserMessage(work.id(), conversation.id(), "采用第一版");
        behavior = input -> understood(input, Type.ACCEPT_OUTLINE, Relation.SINGLE);
        var request = request("accept-1", 0, null, null);
        var first = review(request);
        versions.createPending(work.id(), "下一份待审稿", 0);
        conversations.addUserMessage(work.id(), conversation.id(), "新意见");
        assertEquals(first, review(request));
        assertEquals(1, calls.get());
        assertEquals(1, versions.getCurrentAccepted(work.id()).version());
    }

    @Test
    void sameOperationIdWithChangedBodyIsRejectedBeforeModel() {
        var first = askSequential();
        assertStatus(409, () -> review(request(first.operationId(), 0, null, "换了完整稿")));
        assertEquals(1, calls.get());
    }

    @Test
    void newOperationIdForAlreadyHandledMessageReturnsCanonicalResult() {
        var first = askSequential();
        var result = review(request("same-message-new-id", 0, null, null));
        assertEquals(first, result);
        assertEquals(1, calls.get());
        assertEquals(first, review(request("same-message-new-id", 0, null, null)));
        assertStatus(409, () -> review(request("same-message-new-id", 0, null, "changed")));
    }

    @Test
    void failedModelCallDoesNotConsumeQuestionButSameIdDoesNotRepeatPaidCall() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        behavior = input -> { throw new ModelCallException("controlled failure"); };
        var request = request("failed-answer", 1, first.clarification().id(), "完整修订稿");
        assertThrows(ModelCallException.class, () -> review(request));
        assertThrows(ModelCallException.class, () -> review(request));
        assertEquals(2, calls.get());
        assertEquals("WAITING", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
        behavior = input -> understood(input, Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE);
        var success = review(request("new-retry", 1, first.clarification().id(), "完整修订稿"));
        assertEquals("RESOLVED", success.clarification().status().name());
        assertEquals(3, calls.get());
    }

    @Test
    void failedSaveDoesNotResolveQuestionAndNewOperationCanRetry() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        behavior = input -> understood(input, Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE);
        store.fail = true;
        assertStatus(500, () -> review(request("save-failed", 1, first.clarification().id(), "完整修订稿")));
        assertEquals("WAITING", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
        assertEquals(1, versions.getHistory(work.id()).size());
        store.fail = false;
        assertEquals(2, review(request("save-retry", 1, first.clarification().id(), "完整修订稿")).review().changedVersion().version());
    }

    @Test
    void staleMessageIndexIsRejectedRatherThanProcessingLatestMessageUnderOldId() {
        conversations.addUserMessage(work.id(), conversation.id(), "采用第一版");
        conversations.addUserMessage(work.id(), conversation.id(), "等一下，不采用");
        assertStatus(409, () -> review(request("stale-source", 0, null, null)));
        assertEquals(0, calls.get());
    }

    @Test
    void unrelatedNewRequestInvalidatesEarlierQuestion() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "先不采用，也不修改");
        behavior = input -> {
            assertNull(input.clarification());
            return understood(input, Type.DEFER_OR_REJECT, Relation.SINGLE);
        };
        review(request("new-command", 1, null, null));
        assertEquals("INVALIDATED", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
    }

    @Test
    void sameOperationInFlightIsRejectedWithoutSecondModelCallOrHoldingCommitLocks() throws Exception {
        conversations.addUserMessage(work.id(), conversation.id(), "采用第一版");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        behavior = input -> { started.countDown(); await(release); return understood(input, Type.ACCEPT_OUTLINE, Relation.SINGLE); };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        var request = request("in-flight", 0, null, null);
        try {
            var running = executor.submit(() -> review(request));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertStatus(409, () -> review(request));
            assertStatus(409, () -> review(request("other-id-same-source", 0, null, null)));
            conversations.addUserMessage(work.id(), conversation.id(), "模型等待时仍能发消息");
            release.countDown();
            var failure = assertThrows(ExecutionException.class, () -> running.get(5, TimeUnit.SECONDS));
            assertEquals(409, assertInstanceOf(ResponseStatusException.class, failure.getCause()).getStatusCode().value());
            assertNull(versions.getCurrentAccepted(work.id()));
            assertEquals(1, calls.get());
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test
    void cancellationWhileAnswerModelRunsRejectsLateCommit() throws Exception {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        behavior = input -> { started.countDown(); await(release); return understood(input, Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE); };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var running = executor.submit(() -> review(request("late-answer", 1, first.clarification().id(), "不能提交的完整稿")));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            service.cancelClarification(work.id(), conversation.id(), first.clarification().id());
            release.countDown();
            var failure = assertThrows(ExecutionException.class, () -> running.get(5, TimeUnit.SECONDS));
            assertEquals(409, assertInstanceOf(ResponseStatusException.class, failure.getCause()).getStatusCode().value());
            assertEquals(1, versions.getHistory(work.id()).size());
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test
    void restartingCoordinatorDoesNotPretendToRestoreOldQuestion() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        var restarted = newService(input -> { throw new AssertionError("旧问题不能恢复后调用模型"); });
        assertStatus(404, () -> restarted.reviewIdentified(work.id(), conversation.id(),
                request("after-restart", 1, first.clarification().id(), "不该保存")));
    }

    @Test
    void capacityRejectsNewOperationsBeforeModelAndDoesNotEvictReplayProtection() {
        conversations.addUserMessage(work.id(), conversation.id(), "采用第一版");
        behavior = input -> { throw new ModelCallException("controlled failure"); };
        for (int i = 0; i < 1024; i++) {
            String id = "capacity-" + i;
            assertThrows(ModelCallException.class, () -> review(request(id, 0, null, null)));
        }
        assertStatus(503, () -> review(request("over-capacity", 0, null, null)));
        assertThrows(ModelCallException.class, () -> review(request("capacity-0", 0, null, null)));
        assertEquals(1024, calls.get());
        assertEquals(1, versions.getHistory(work.id()).size());
    }

    @Test
    void explicitDeferralAnswerCancelsQuestionWithoutChangingPendingOutline() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "先不改了");
        behavior = input -> understood(input, Type.DEFER_OR_REJECT, Relation.SINGLE);
        var result = review(request("cancel-by-answer", 1, first.clarification().id(), null));
        assertEquals("CANCELLED", result.clarification().status().name());
        assertEquals("NO_CHANGE", result.review().decision().action().name());
        assertEquals(1, versions.getHistory(work.id()).size());
    }

    @Test
    void newQuestionSupersedesOnlyPreviousConversationQuestion() {
        var first = askSequential();
        conversations.addUserMessage(work.id(), conversation.id(), "如果结尾好了就采用");
        behavior = input -> understood(input, Type.ACCEPT_OUTLINE, Relation.CONDITIONAL);
        var next = review(request("another-question", 1, null, null));
        assertEquals("WAITING", next.clarification().status().name());
        assertEquals("INVALIDATED", service.getClarification(work.id(), conversation.id(), first.clarification().id()).status().name());
        conversations.addUserMessage(work.id(), conversation.id(), "先修订");
        assertStatus(409, () -> review(request("reply-old", 2, first.clarification().id(), "完整稿")));
        assertEquals(2, calls.get());
    }

    private OutlineConversationReviewService newService(OutlineIntentInterpreter interpreter) {
        return new OutlineConversationReviewService(conversations, versions,
                new OutlineReviewService(interpreter, new OutlineRoutingPolicy(0.8), versions), requirements);
    }
    private OutlineConversationReviewResult askSequential() {
        conversations.addUserMessage(work.id(), conversation.id(), "先修改第二幕，再给我看");
        return review(request("question-1", 0, null, null));
    }
    private ReviewOutlineConversationRequest request(String id, int source, String question, String content) {
        return new ReviewOutlineConversationRequest(1, content, id, source, question);
    }
    private OutlineConversationReviewResult review(ReviewOutlineConversationRequest request) {
        return service.reviewIdentified(work.id(), conversation.id(), request);
    }
    private static OutlineUnderstanding understood(OutlineRoutingInput input, Type type, Relation relation) {
        return new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD, List.of(intent(input, type)), relation,
                type == Type.REQUEST_OUTLINE_REVISION ? "修改第二幕" : null, null, 0.95);
    }
    private static Intent intent(OutlineRoutingInput input, Type type) {
        return new Intent(type, input.targetRef(), List.of(new Evidence(input.messageRef(), input.userMessage())));
    }
    private static void assertStatus(int expected, Runnable action) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, action::run).getStatusCode().value());
    }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("等待超时"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
    }
    private static final class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        boolean fail;
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot snapshot) throws IOException {
            if (fail) throw new IOException("controlled failure");
            saved = snapshot;
        }
    }
}
