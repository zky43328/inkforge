package com.shinianjava.application.publication;

import com.shinianjava.agent.context.*;
import com.shinianjava.agent.skill.*;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class WritingContextTest {
    final WorkService works = new WorkService();
    final WorkConversationService conversations = new WorkConversationService(works);
    final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    final String work = works.create("寻找亲人").id();
    final String conversation = conversations.create(work).id();
    final PublicationServiceTest.Store store = new PublicationServiceTest.Store();
    final WritingSnapshotService snapshots;
    final PlatformProfileCatalog catalog = new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader()));
    final PublicationService publication;
    final WritingContextService contexts;
    WritingContextTest() throws IOException {
        snapshots = new WritingSnapshotService(store);
        publication = new PublicationService(works, conversations, requirements, snapshots, catalog);
        contexts = service(catalog);
    }
    WritingContextService service(PlatformProfileCatalog skills) {
        return new WritingContextService(works, conversations, requirements, snapshots, skills, new WritingContextAssembler());
    }
    void adopt() throws IOException {
        snapshots.createPendingOutline(work, "已采用大纲", 0); snapshots.acceptOutline(work, 1);
    }
    void select(String profile, long revision) {
        publication.select(work, conversation, PublicationServiceTest.option("select-" + revision, 1,
                requirements.getSnapshot(work).version(), revision, profile));
    }
    @ParameterizedTest @ValueSource(strings={"zhihu_yanxuan", "zhihu_yanxuan_female", "zhihu_yanxuan_male"})
    void preparesExactlyOneCompleteSkillAndTheAdoptedOutlineWithoutWrites(String profile) throws Exception {
        adopt(); select(profile, 0);
        snapshots.createPendingOutline(work, "新待审稿不应变成正式输入", 0);
        conversations.addUserMessage(work, conversation, "悲剧结局");
        requirements.confirm(work, "ending", "悲剧", conversation, 0);
        var before = snapshots.current(); int saves = store.saves;
        var messages = conversations.getMessages(work, conversation);
        var context = contexts.prepare(work, conversation);
        assertEquals("PREPARED", context.stage());
        assertEquals("已采用大纲", context.outline().content());
        assertEquals(1, context.basis().acceptedOutlineVersion());
        assertEquals(1, context.basis().requirementVersion());
        assertEquals(1, context.basis().selectionRevision());
        assertEquals("悲剧", context.requirements().requirements().get(0).value());
        assertEquals(catalog.load(profile), context.skill());
        for (var resource : context.skill().resources()) {
            String full = new DefaultResourceLoader().getResource("classpath:skills/" + context.skill().skillId()
                    + "/" + resource.path()).getContentAsString(StandardCharsets.UTF_8);
            assertTrue(context.skill().instructions().contains(full));
        }
        assertEquals(2, context.skill().resources().size());
        assertEquals(context.selection().skill().bundleSha256(), context.skill().bundleSha256());
        assertThrows(UnsupportedOperationException.class, () -> context.skill().resources().clear());
        assertThrows(UnsupportedOperationException.class, () -> context.requirements().requirements().clear());
        assertSame(before, snapshots.current()); assertEquals(saves, store.saves);
        assertEquals(messages, conversations.getMessages(work, conversation));
    }
    @Test void pendingOnlyAndMissingSelectionCannotPrepare() throws Exception {
        snapshots.createPendingOutline(work, "待审", 0);
        assertEquals("OUTLINE_REQUIRED", assertThrows(PublicationFailure.class,
                () -> contexts.prepare(work, conversation)).code());
        snapshots.acceptOutline(work, 1);
        assertEquals("PLATFORM_REQUIRED", assertThrows(PublicationFailure.class,
                () -> contexts.prepare(work, conversation)).code());
    }
    @ParameterizedTest @ValueSource(strings={"outline", "requirements", "selection"})
    void oldPreparedContextCannotBeCommittedAfterInputChanges(String change) throws Exception {
        adopt(); select("zhihu_yanxuan_female", 0);
        var old = contexts.prepare(work, conversation);
        switch (change) {
            case "outline" -> { snapshots.createPendingOutline(work, "新正式稿", 0); snapshots.acceptOutline(work, 2); }
            case "requirements" -> {
                conversations.addUserMessage(work, conversation, "新要求");
                requirements.confirm(work, "ending", "悲剧", conversation, 0);
            }
            default -> select("zhihu_yanxuan_male", 1);
        }
        var committed = new AtomicBoolean();
        assertThrows(PublicationFailure.class, () -> contexts.commitIfCurrent(work, conversation, old,
                () -> committed.getAndSet(true)));
        assertFalse(committed.get());
        assertEquals("已采用大纲", old.outline().content());
        assertEquals("zhihu_yanxuan_female", old.selection().profileId());
        assertEquals(1, old.basis().selectionRevision());
    }
    @Test void aNewPendingDraftDoesNotReplaceTheFormalInputAndPlatformSurvivesAdoption() throws Exception {
        adopt(); select("zhihu_yanxuan_female", 0);
        var old = contexts.prepare(work, conversation);
        snapshots.createPendingOutline(work, "第二版", 0);
        assertEquals(old, contexts.prepare(work, conversation));
        assertEquals("ok", contexts.commitIfCurrent(work, conversation, old, () -> "ok"));
        snapshots.acceptOutline(work, 2);
        var current = contexts.prepare(work, conversation);
        assertEquals(2, current.outline().version());
        assertEquals(old.selection(), current.selection());
    }
    @Test void changedSkillRequiresReconfirmationAndInvalidatesOldInputEvenWithSameVersion() throws Exception {
        adopt(); select("zhihu_yanxuan_female", 0);
        var old = contexts.prepare(work, conversation);
        var updated = new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader() {
            @Override public Resource getResource(String path) {
                if (path.equals("classpath:skills/zhihu-yanxuan-female/references/format.md"))
                    return new ByteArrayResource("changed-format".getBytes(StandardCharsets.UTF_8));
                return super.getResource(path);
            }
        }));
        var changed = service(updated);
        assertEquals("SKILL_RECONFIRM_REQUIRED", assertThrows(PublicationFailure.class,
                () -> changed.prepare(work, conversation)).code());
        var updatedPublication = new PublicationService(works, conversations, requirements, snapshots, updated);
        updatedPublication.select(work, conversation, PublicationServiceTest.option("reconfirm", 1, 0, 1, "zhihu_yanxuan_female"));
        var next = changed.prepare(work, conversation);
        assertEquals(2, next.selection().revision());
        assertEquals(old.skill().version(), next.skill().version());
        assertNotEquals(old.skill().bundleSha256(), next.skill().bundleSha256());
        assertThrows(PublicationFailure.class, () -> changed.commitIfCurrent(work, conversation, old, () -> "bad"));
    }
    @Test void foreignConversationAndUnknownWorkCannotPreviewOrCommit() throws Exception {
        adopt(); select("zhihu_yanxuan", 0);
        String other = works.create("其他作品").id();
        var old = contexts.prepare(work, conversation);
        assertEquals(403, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> contexts.prepare(other, conversation)).getStatusCode().value());
        assertEquals(404, assertThrows(PublicationFailure.class,
                () -> contexts.prepare("missing", conversation)).status());
        assertThrows(RuntimeException.class, () -> contexts.commitIfCurrent(other, conversation, old, () -> "bad"));
    }
    @Test void currentnessGuardHoldsSnapshotLockUntilShortCommitCompletes() throws Exception {
        adopt(); select("zhihu_yanxuan", 0);
        var input = contexts.prepare(work, conversation);
        var inside = new CountDownLatch(1); var release = new CountDownLatch(1); var attempting = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var commit = executor.submit(() -> contexts.commitIfCurrent(work, conversation, input, () -> {
                inside.countDown();
                try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("timeout"); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return snapshots.getCurrentAcceptedOutline(work).version();
            }));
            assertTrue(inside.await(5, TimeUnit.SECONDS));
            var update = executor.submit(() -> { attempting.countDown(); snapshots.createPendingOutline(work, "new", 0); return true; });
            assertTrue(attempting.await(5, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> update.get(100, TimeUnit.MILLISECONDS));
            release.countDown(); assertEquals(1, commit.get(5, TimeUnit.SECONDS)); assertTrue(update.get(5, TimeUnit.SECONDS));
        } finally { release.countDown(); executor.shutdownNow(); }
    }
}
