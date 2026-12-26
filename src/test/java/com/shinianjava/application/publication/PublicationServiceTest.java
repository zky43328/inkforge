package com.shinianjava.application.publication;

import com.shinianjava.agent.skill.SkillCatalog;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class PublicationServiceTest {
    static class Store implements WritingSnapshotStore {
        WritingSnapshot value = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        boolean fail, unexpected; int saves;
        public WritingSnapshot load() { return value; }
        public void save(WritingSnapshot next) throws IOException {
            if (unexpected) throw new IllegalStateException("test unexpected storage failure");
            if (fail) throw new IOException("test failure");
            value = next; saves++;
        }
    }
    final WorkService works = new WorkService();
    final WorkConversationService conversations = new WorkConversationService(works);
    final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    final String work = works.create("寻找亲人").id();
    final String conversation = conversations.create(work).id();
    final Store store = new Store();
    final WritingSnapshotService snapshots;
    final PlatformProfileCatalog catalog = new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader()));
    final PublicationService service;
    PublicationServiceTest() throws IOException {
        snapshots = new WritingSnapshotService(store);
        service = new PublicationService(works, conversations, requirements, snapshots, catalog, 1024);
    }
    void adopt() throws IOException {
        snapshots.createPendingOutline(work, "采用稿", 0);
        snapshots.acceptOutline(work, 1);
    }
    static PublicationRequest option(String id, int outline, long requirements, long selection, String profile) {
        return new PublicationRequest(id, outline, requirements, selection,
                new PublicationRequest.Input("OPTION", profile, null));
    }
    PublicationRequest request(String id, long selection, String profile) { return option(id, 1, 0, selection, profile); }

    @Test void setupCannotTreatPendingOutlineAsAdopted() throws IOException {
        assertEquals("REQUIRE_OUTLINE", service.setup(work, conversation).stage());
        snapshots.createPendingOutline(work, "只有待审", 0);
        assertEquals("REQUIRE_OUTLINE", service.setup(work, conversation).stage());
        assertNull(service.setup(work, conversation).basis().acceptedOutlineVersion());
        assertEquals(0, service.setup(work, conversation).basis().selectionRevision());
    }
    @Test void explicitOptionWorksWithoutInventingAnAuthorMessage() throws IOException {
        adopt();
        assertEquals("SELECT_PLATFORM", service.setup(work, conversation).stage());
        var result = service.select(work, conversation, request("choose", 0, "zhihu_yanxuan_female"));
        assertEquals("SELECTED", result.outcome());
        assertEquals(1, result.receipt().revision());
        assertEquals("zhihu_yanxuan_female", result.receipt().profileId());
        assertEquals(catalog.load("zhihu_yanxuan_female").bundleSha256(), result.receipt().skill().bundleSha256());
        assertEquals("OPTION", result.receipt().source().mode());
        assertNull(result.receipt().source().sourceMessageIndex());
        assertTrue(conversations.getMessages(work, conversation).isEmpty());
        assertEquals("READY_FOR_CHAPTER_SETUP", service.setup(work, conversation).stage());
    }
    @Test void replayReturnsTheHistoricalReceiptAfterLaterSwitchesAndOutlineAdoptions() throws IOException {
        adopt();
        var original = request("first", 0, "zhihu_yanxuan_female");
        var first = service.select(work, conversation, original);
        service.select(work, conversation, request("switch", 1, "zhihu_yanxuan_male"));
        snapshots.createPendingOutline(work, "新采用稿", 0); snapshots.acceptOutline(work, 2);
        assertEquals(first, service.select(work, conversation, original));
        assertEquals(first, service.get(work, conversation, "first"));
        assertEquals("zhihu_yanxuan_male", service.setup(work, conversation).selection().profileId());
        assertEquals(2, service.setup(work, conversation).basis().acceptedOutlineVersion());
        assertEquals(1, first.receipt().acceptedOutlineVersion());
    }
    @Test void unchangedChoiceDoesNotSaveOrIncrementTheSelectionRevision() throws IOException {
        adopt();
        service.select(work, conversation, request("first", 0, "zhihu_yanxuan"));
        int before = store.saves;
        var same = service.select(work, conversation, request("same", 1, "zhihu_yanxuan"));
        assertEquals("UNCHANGED", same.outcome());
        assertEquals(1, same.receipt().revision());
        assertEquals(before, store.saves);
        assertEquals(1, service.history(work, conversation).size());
    }
    @Test void aUsedOperationCannotBeReboundToAnotherPayload() throws IOException {
        adopt();
        service.select(work, conversation, request("first", 0, "zhihu_yanxuan"));
        var error = assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, request("first", 1, "zhihu_yanxuan_male")));
        assertEquals("OPERATION_MISMATCH", error.code());
        assertEquals(1, service.history(work, conversation).size());
    }
    @Test void staleSelectionCannotOverwriteTheOtherConversation() throws IOException {
        adopt();
        String other = conversations.create(work).id();
        service.select(work, other, request("other", 0, "zhihu_yanxuan_male"));
        var error = assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, request("stale", 0, "zhihu_yanxuan_female")));
        assertEquals(409, error.status());
        assertEquals("zhihu_yanxuan_male", service.setup(work, conversation).selection().profileId());
    }
    @Test void staleRequirementVersionStopsBeforeSaving() throws IOException {
        adopt();
        conversations.addUserMessage(work, conversation, "结局温暖");
        requirements.confirm(work, "ending", "温暖", conversation, 0);
        int before = store.saves;
        assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, request("stale", 0, "zhihu_yanxuan")));
        assertEquals(before, store.saves);
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void staleAcceptedVersionAndNoAcceptedVersionAreRejected() throws IOException {
        assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, request("early", 0, "zhihu_yanxuan")));
        adopt();
        snapshots.createPendingOutline(work, "new", 0); snapshots.acceptOutline(work, 2);
        assertThrows(PublicationFailure.class,
                () -> service.select(work, conversation, request("stale", 0, "zhihu_yanxuan")));
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void saveFailureIsReplayableAndANewIdCanRetryWithoutDuplicatingHistory() throws IOException {
        adopt();
        store.fail = true;
        var request = request("failure", 0, "zhihu_yanxuan_female");
        var failed = service.select(work, conversation, request);
        assertEquals(500, failed.httpStatus()); assertNull(failed.receipt());
        assertEquals("PLATFORM_SAVE_FAILED", failed.error().code());
        assertTrue(service.history(work, conversation).isEmpty());
        store.fail = false;
        assertEquals(failed, service.select(work, conversation, request));
        assertEquals(failed, service.get(work, conversation, "failure"));
        var retried = service.select(work, conversation, request("retry", 0, "zhihu_yanxuan_female"));
        assertEquals(1, retried.receipt().revision());
        assertEquals(1, service.history(work, conversation).size());
    }
    @Test void capacityDoesNotEvictACompletedReceipt() throws IOException {
        adopt();
        var small = new PublicationService(works, conversations, requirements, snapshots, catalog, 1);
        small.select(work, conversation, request("first", 0, "zhihu_yanxuan"));
        var error = assertThrows(PublicationFailure.class,
                () -> small.select(work, conversation, request("second", 1, "zhihu_yanxuan_female")));
        assertEquals(503, error.status());
        assertEquals(1, small.get(work, conversation, "first").receipt().revision());
    }
    @Test void unexpectedStorageFailureDoesNotLeaveAnOperationRunningOrClaimNothingWasSaved() throws IOException {
        adopt();
        store.unexpected = true;
        var request = request("unexpected", 0, "zhihu_yanxuan_female");
        var result = service.select(work, conversation, request);
        assertEquals("FAILED", result.outcome());
        assertEquals(500, result.httpStatus());
        assertEquals("COMMIT_RESULT_UNKNOWN", result.error().code());
        assertFalse(result.message().contains("原设置保留"));
        assertEquals(result, service.get(work, conversation, "unexpected"));
        store.unexpected = false;
        assertEquals(result, service.select(work, conversation, request));
        assertTrue(service.history(work, conversation).isEmpty());
    }
    @Test void changedPackagedSkillRequiresExplicitReconfirmation() throws IOException {
        adopt();
        service.select(work, conversation, request("first", 0, "zhihu_yanxuan_female"));
        var changedCatalog = new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader() {
            @Override public Resource getResource(String path) {
                if (path.equals("classpath:skills/zhihu-yanxuan-female/references/format.md"))
                    return new ByteArrayResource("updated-format".getBytes(StandardCharsets.UTF_8));
                return super.getResource(path);
            }
        }));
        var changed = new PublicationService(works, conversations, requirements, snapshots, changedCatalog, 1024);
        assertEquals("RECONFIRM_SKILL", changed.setup(work, conversation).stage());
        var result = changed.select(work, conversation, request("confirm-update", 1, "zhihu_yanxuan_female"));
        assertEquals(2, result.receipt().revision());
        assertEquals("READY_FOR_CHAPTER_SETUP", changed.setup(work, conversation).stage());
        assertEquals(2, changed.history(work, conversation).size());
    }
    @Test void unknownOperationCannotProveThatNoSelectionWasSaved() {
        var missing = assertThrows(PublicationFailure.class, () -> service.get(work, conversation, "unknown"));
        assertEquals(404, missing.status());
        assertFalse(missing.getMessage().contains("本次未保存"));
    }
    @Test void twoConcurrentChoicesWithTheSameBasisProduceOnlyOneRevision() throws Exception {
        adopt();
        String other = conversations.create(work).id();
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> race(start, conversation, "a", "zhihu_yanxuan_female"));
            var second = executor.submit(() -> race(start, other, "b", "zhihu_yanxuan_male"));
            start.countDown();
            var statuses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertEquals(1, statuses.stream().filter(s -> s == 200).count());
            assertEquals(1, statuses.stream().filter(s -> s == 409).count());
            assertEquals(1, service.history(work, conversation).size());
        } finally { start.countDown(); executor.shutdownNow(); }
    }
    int race(CountDownLatch start, String conversation, String id, String profile) throws InterruptedException {
        start.await();
        try { return service.select(work, conversation, request(id, 0, profile)).httpStatus(); }
        catch (PublicationFailure failure) { return failure.status(); }
    }
}
