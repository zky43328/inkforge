package com.shinianjava.application.publication;

import com.shinianjava.agent.routing.platform.*;
import com.shinianjava.agent.skill.SkillCatalog;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.DefaultResourceLoader;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class PublicationMessageServiceTest {
    final WorkService works = new WorkService();
    final WorkConversationService conversations = new WorkConversationService(works);
    final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    final String work = works.create("邮递员寻找亲人").id(), conversation = conversations.create(work).id();
    final PublicationServiceTest.Store store = new PublicationServiceTest.Store();
    final WritingSnapshotService snapshots;
    final PlatformProfileCatalog catalog = new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader()));
    final AtomicInteger calls = new AtomicInteger();
    Function<PlatformSelectionInput, PlatformSelectionDecision> answer = input -> decision(input, "SELECT", "zhihu_yanxuan_female");
    final PlatformSelectionInterpreter interpreter = input -> { calls.incrementAndGet(); return answer.apply(input); };
    final PublicationService service;
    PublicationMessageServiceTest() throws IOException {
        snapshots = new WritingSnapshotService(store);
        snapshots.createPendingOutline(work, "已审阅的大纲", 0); snapshots.acceptOutline(work, 1);
        conversations.addUserMessage(work, conversation, "选择知乎女频，结局温暖团圆");
        service = new PublicationService(works, conversations, requirements, snapshots, catalog, interpreter, 1024);
    }
    static PlatformSelectionDecision decision(PlatformSelectionInput input, String action, String profile) {
        return new PlatformSelectionDecision(PlatformSelectionDecision.Action.valueOf(action), profile, "测试解释结果",
                List.of(new PlatformSelectionDecision.Evidence(input.sourceMessageIndex(),
                        input.messages().get(input.sourceMessageIndex()).content())));
    }
    PublicationRequest message(String id) { return message(id, 0, 0); }
    PublicationRequest message(String id, int index, long revision) {
        return new PublicationRequest(id, 1, 0L, revision, new PublicationRequest.Input("MESSAGE", null, index));
    }
    PublicationRequest option(String id, long revision, String profile) {
        return PublicationServiceTest.option(id, 1, 0, revision, profile);
    }
    @Test void savesTheInterpretedChoiceWithAuthorSourceAndFrozenMetadata() {
        var result = service.select(work, conversation, message("first"));
        assertEquals("SELECTED", result.outcome());
        assertEquals("MESSAGE", result.receipt().source().mode());
        assertEquals(0, result.receipt().source().sourceMessageIndex());
        assertEquals("zhihu_yanxuan_female", result.receipt().profileId());
        assertEquals("platform-selection-v1", result.interpretation().schemaVersion());
        assertEquals(0, result.interpretation().basis().selectionRevision());
        assertEquals(1, result.interpretation().basis().acceptedOutlineVersion());
        assertEquals(1, conversations.getMessages(work, conversation).size());
        assertEquals(1, calls.get());
    }
    @Test void askDetailsDoesNotSaveOrInventAnAssistantMessage() {
        answer = input -> decision(input, "ASK_DETAILS", null);
        int saved = store.saves;
        var result = service.select(work, conversation, message("ask"));
        assertEquals("ASK_DETAILS", result.outcome());
        assertNull(result.receipt());
        assertTrue(result.message().contains("通用"));
        assertTrue(result.message().contains("选择知乎女频，结局温暖团圆"));
        assertEquals(saved, store.saves);
        assertEquals(1, conversations.getMessages(work, conversation).size());
    }
    @Test void historicSuccessAndAliasesKeepTheOriginalReceiptAfterNewOutlineAndMessages() throws IOException {
        var original = service.select(work, conversation, message("first"));
        conversations.addUserMessage(work, conversation, "新消息");
        snapshots.createPendingOutline(work, "新稿", 1); snapshots.acceptOutline(work, 2);
        assertEquals(original, service.select(work, conversation, message("first")));
        var alias = service.select(work, conversation, message("alias"));
        assertEquals("alias", alias.operationId());
        assertEquals(original.receipt(), alias.receipt());
        assertEquals(original.interpretation(), alias.interpretation());
        assertEquals(alias, service.get(work, conversation, "alias"));
        assertEquals(1, calls.get());
        assertEquals(1, service.history(work, conversation).size());
    }
    @Test void completedQuestionIsReplayedForTheSameSourceInsteadOfBeingReinterpreted() {
        answer = input -> decision(input, "ASK_DETAILS", null);
        var first = service.select(work, conversation, message("ask"));
        conversations.addUserMessage(work, conversation, "我重新回答");
        answer = input -> decision(input, "SELECT", "zhihu_yanxuan_female");
        var alias = service.select(work, conversation, message("ask-alias"));
        assertEquals(first.outcome(), alias.outcome());
        assertEquals(1, calls.get());
        assertTrue(service.history(work, conversation).isEmpty());
        assertEquals("SELECTED", service.select(work, conversation, message("answer", 1, 0)).outcome());
        assertEquals(2, calls.get());
    }
    @Test void neitherAnIdNorCompletedSourceCanBeReboundToAnotherBasis() {
        service.select(work, conversation, message("first"));
        assertEquals("OPERATION_MISMATCH", assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, message("first", 0, 1))).code());
        assertEquals("OPERATION_MISMATCH", assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, message("other", 0, 1))).code());
        assertEquals(1, calls.get());
    }
    @ParameterizedTest @ValueSource(ints = {-1, 2})
    void invalidSourceIsRejectedBeforeTheInterpreter(int index) {
        var failure = assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, message("invalid", index, 0)));
        assertEquals(400, failure.status());
        assertEquals(0, calls.get());
    }
    @Test void earlierUserAndLastAssistantMessagesCannotBeUsedAsNewAnswers() {
        conversations.addAssistantMessage(work, conversation, 1, "请选择频道");
        assertEquals("INVALID_SOURCE", assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, message("old", 0, 0))).code());
        assertEquals("INVALID_SOURCE", assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, message("assistant", 1, 0))).code());
        assertEquals(0, calls.get());
    }
    @Test void staleBasisStopsBeforeAnyModelCall() {
        requirements.confirm(work, "ending", "温暖团圆", conversation, 0);
        assertEquals("BASIS_CHANGED", assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, message("stale"))).code());
        assertEquals(0, calls.get());
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void interpreterFailureReplaysOldFailureButReleasesSourceForANewIdRetry() {
        answer = input -> { throw new PlatformInterpretationException("OUTPUT_TRUNCATED"); };
        var failed = service.select(work, conversation, message("failed"));
        assertEquals(502, failed.httpStatus());
        assertEquals("OUTPUT_TRUNCATED", failed.error().code());
        assertEquals(failed, service.get(work, conversation, "failed"));
        answer = input -> decision(input, "SELECT", "zhihu_yanxuan_female");
        assertEquals(failed, service.select(work, conversation, message("failed")));
        assertEquals(1, calls.get());
        assertEquals("SELECTED", service.select(work, conversation, message("retry")).outcome());
        assertEquals(2, calls.get());
    }
    @Test void invalidAdapterEvidenceIsCheckedAgainAtTheApplicationBoundary() {
        answer = input -> new PlatformSelectionDecision(PlatformSelectionDecision.Action.SELECT, "zhihu_yanxuan_female",
                "错误来源", List.of(new PlatformSelectionDecision.Evidence(0, "不存在的原话")));
        var result = service.select(work, conversation, message("invalid-evidence"));
        assertEquals(502, result.httpStatus());
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void unexpectedInterpreterExceptionIsAModelFailureRatherThanABasisConflict() {
        answer = input -> { throw new IllegalStateException("private interpreter internals"); };
        var result = service.select(work, conversation, message("unexpected-model"));
        assertEquals(502, result.httpStatus());
        assertEquals("MODEL_CALL_FAILED", result.error().code());
        assertFalse(result.message().contains("private"));
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void ioSaveFailureCanRetryWithANewIdWithoutDuplicatingHistory() {
        store.fail = true;
        var failed = service.select(work, conversation, message("io-failed"));
        assertEquals("PLATFORM_SAVE_FAILED", failed.error().code());
        store.fail = false;
        assertEquals(failed, service.select(work, conversation, message("io-failed")));
        assertEquals("SELECTED", service.select(work, conversation, message("retry")).outcome());
        assertEquals(1, service.history(work, conversation).size());
        assertEquals(2, calls.get());
    }
    @Test void uncertainCommitKeepsTheSourceReservedForInvestigation() {
        store.unexpected = true;
        var result = service.select(work, conversation, message("unknown"));
        assertEquals("COMMIT_RESULT_UNKNOWN", result.error().code());
        store.unexpected = false;
        var alias = service.select(work, conversation, message("alias"));
        assertEquals("COMMIT_RESULT_UNKNOWN", alias.error().code());
        assertEquals(1, calls.get());
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void sameChoiceAfterAnOptionDoesNotAddARevision() {
        service.select(work, conversation, option("click", 0, "zhihu_yanxuan_female"));
        assertEquals(0, calls.get());
        int saves = store.saves;
        var result = service.select(work, conversation, message("message", 0, 1));
        assertEquals("UNCHANGED", result.outcome());
        assertEquals(saves, store.saves);
        assertEquals(1, service.history(work, conversation).size());
    }
    @Test void aliasCapacityDoesNotEvictReceiptsOrSpendAnotherCall() {
        var small = new PublicationService(works, conversations, requirements, snapshots, catalog, interpreter, 2);
        small.select(work, conversation, message("first"));
        small.select(work, conversation, message("alias"));
        assertEquals(503, assertThrows(PublicationFailure.class,
                () -> small.select(work, conversation, message("third"))).status());
        assertEquals("SELECTED", small.get(work, conversation, "first").outcome());
        assertEquals(1, calls.get());
    }
    @Test void runningSameSourceAliasesAreQueryableAndReuseOneInterpreterCall() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        answer = input -> { entered.countDown(); await(release); return decision(input, "SELECT", "zhihu_yanxuan_female"); };
        try {
            var active = executor.submit(() -> service.select(work, conversation, message("active")));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            var alias = executor.submit(() -> service.select(work, conversation, message("alias"))).get(3, TimeUnit.SECONDS);
            assertEquals(409, alias.httpStatus());
            assertEquals("RUNNING", alias.outcome());
            assertEquals(200, service.get(work, conversation, "alias").httpStatus());
            release.countDown();
            var selected = active.get(3, TimeUnit.SECONDS);
            assertEquals(selected.receipt(), service.get(work, conversation, "alias").receipt());
            assertEquals(1, calls.get());
            assertEquals(1, service.history(work, conversation).size());
        } finally { release.countDown(); executor.shutdownNow(); }
    }
    @ParameterizedTest @ValueSource(strings = {"message", "requirement", "pending-outline", "accepted-outline", "platform"})
    void changesWhileTheModelWaitsAreNotBlockedAndMakeItsDecisionStale(String change) throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        answer = input -> { entered.countDown(); await(release); return decision(input, "SELECT", "zhihu_yanxuan_female"); };
        try {
            var active = executor.submit(() -> service.select(work, conversation, message("waiting")));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            executor.submit(() -> {
                try {
                    switch (change) {
                        case "message" -> conversations.addUserMessage(work, conversation, "先等等");
                        case "requirement" -> requirements.confirm(work, "ending", "温暖团圆", conversation, 0);
                        case "pending-outline" -> snapshots.createPendingOutline(work, "新待审稿", 0);
                        case "accepted-outline" -> { snapshots.createPendingOutline(work, "新正式稿", 0); snapshots.acceptOutline(work, 2); }
                        default -> {
                            String other = conversations.create(work).id();
                            service.select(work, other, option("other", 0, "zhihu_yanxuan_male"));
                        }
                    }
                } catch (IOException error) { throw new RuntimeException(error); }
            }).get(3, TimeUnit.SECONDS);
            release.countDown();
            var failed = active.get(3, TimeUnit.SECONDS);
            assertEquals(409, failed.httpStatus());
            assertEquals("BASIS_CHANGED", failed.error().code());
            assertEquals(failed, service.get(work, conversation, "waiting"));
            assertEquals(change.equals("platform") ? 1 : 0, service.history(work, conversation).size());
            if (change.equals("platform")) assertEquals("zhihu_yanxuan_male", service.history(work, conversation).get(0).profileId());
        } finally { release.countDown(); executor.shutdownNow(); }
    }
    static void await(CountDownLatch latch) {
        try { if (!latch.await(6, TimeUnit.SECONDS)) throw new AssertionError("blocked interpreter timed out"); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
    }
}
