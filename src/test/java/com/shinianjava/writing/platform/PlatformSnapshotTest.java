package com.shinianjava.writing.platform;

import com.shinianjava.writing.snapshot.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PlatformSnapshotTest {
    @TempDir Path temporary;
    static class Store implements WritingSnapshotStore {
        WritingSnapshot value = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        boolean fail;
        public WritingSnapshot load() { return value; }
        public void save(WritingSnapshot next) throws IOException {
            if (fail) throw new IOException("test save failure");
            value = next;
        }
    }
    static PlatformSelection selection(String work, long revision, String profile, int outline) {
        return new PlatformSelection(work, revision, "zhihu_yanxuan", profile,
                new PlatformSelection.SkillBinding("test-skill", "1.0.0", "a".repeat(64), List.of(
                        new PlatformSelection.Resource("SKILL.md", "b".repeat(64), 100),
                        new PlatformSelection.Resource("references/format.md", "c".repeat(64), 200))),
                outline, 0, new PlatformSelection.Source("OPTION", "conversation", null, "selection-" + revision));
    }
    WritingSnapshotService accepted(Store store) throws IOException {
        var service = new WritingSnapshotService(store);
        service.createPendingOutline("work", "采用大纲", 0);
        service.acceptOutline("work", 1);
        return service;
    }
    void first(WritingSnapshotService service) throws IOException {
        service.selectPlatformIfUnchanged("work", service.getOutlineHistory("work"), 0,
                selection("work", 1, "zhihu_yanxuan_female", 1));
    }
    @Test void savingAndReloadingKeepsSelectionAndExactSkillReferences() throws IOException {
        var file = temporary.resolve("snapshot.json");
        var service = new WritingSnapshotService(new FileWritingSnapshotStore(file.toString()));
        service.createPendingOutline("work", "大纲", 0);
        service.acceptOutline("work", 1);
        first(service);
        var reloaded = new WritingSnapshotService(new FileWritingSnapshotStore(file.toString()));
        var value = reloaded.getCurrentPlatformSelection("work");
        assertEquals(1, value.revision());
        assertEquals("zhihu_yanxuan_female", value.profileId());
        assertEquals("a".repeat(64), value.skill().bundleSha256());
        assertEquals("references/format.md", value.skill().resources().get(1).path());
        assertEquals(1, reloaded.getCurrentAcceptedOutline("work").version());
        assertThrows(UnsupportedOperationException.class, () -> reloaded.getPlatformSelections("work").clear());
    }
    @Test void legacyFileWithoutSelectionHistoryLoadsEmpty() throws IOException {
        var file = temporary.resolve("legacy.json");
        Files.writeString(file, "{\"storyDate\":{\"stories\":{},\"versions\":{}},\"candidates\":{},\"outlines\":{}}");
        assertTrue(new WritingSnapshotService(new FileWritingSnapshotStore(file.toString())).getPlatformSelections("work").isEmpty());
    }
    @Test void failedSavePublishesNeitherNewSelectionNorPartialHistory() throws IOException {
        var store = new Store();
        var service = accepted(store);
        first(service);
        var original = service.current();
        store.fail = true;
        assertThrows(IOException.class, () -> service.selectPlatformIfUnchanged("work", service.getOutlineHistory("work"), 1,
                selection("work", 2, "zhihu_yanxuan_male", 1)));
        assertSame(original, service.current());
        assertSame(original, store.value);
        assertEquals(1, service.getPlatformSelections("work").size());
    }
    @Test void staleRevisionCannotOverwriteAnotherSelection() throws IOException {
        var service = accepted(new Store());
        first(service);
        assertThrows(IllegalStateException.class, () -> service.selectPlatformIfUnchanged("work", service.getOutlineHistory("work"), 0,
                selection("work", 1, "zhihu_yanxuan_male", 1)));
        assertEquals("zhihu_yanxuan_female", service.getCurrentPlatformSelection("work").profileId());
    }
    @Test void newPendingOutlineDuringPreparationRejectsTheOldDecision() throws IOException {
        var service = accepted(new Store());
        var basis = service.getOutlineHistory("work");
        service.createPendingOutline("work", "新的待审稿", 0);
        assertThrows(IllegalStateException.class, () -> service.selectPlatformIfUnchanged("work", basis, 0,
                selection("work", 1, "zhihu_yanxuan", 1)));
        assertNull(service.getCurrentPlatformSelection("work"));
    }
    @Test void unadoptedOutlineCannotAuthorizeAPlatformSelection() throws IOException {
        var service = new WritingSnapshotService(new Store());
        service.createPendingOutline("work", "未采用", 0);
        assertThrows(IllegalStateException.class, () -> service.selectPlatformIfUnchanged("work", service.getOutlineHistory("work"), 0,
                selection("work", 1, "zhihu_yanxuan", 1)));
    }
    @Test void selectedHistorySurvivesEveryExistingWritingMutation() throws IOException {
        var service = accepted(new Store());
        first(service);
        var story = service.createStory("标题", "正文");
        assertSelected(service);
        service.updateStory(story.id(), "新标题", "新正文"); assertSelected(service);
        service.restoreStory(story.id(), 1); assertSelected(service);
        var rejected = service.createCandidate(story.id(), "候选", "内容"); assertSelected(service);
        service.rejectCandidate(rejected.id()); assertSelected(service);
        var original = service.createCandidate(story.id(), "候选2", "内容2");
        int version = service.getVersions(story.id()).get(service.getVersions(story.id()).size() - 1).version();
        var merged = service.createMergedCandidate(original.id(), version, "合并", "合并内容"); assertSelected(service);
        service.acceptCandidate(merged.id()); assertSelected(service);
        service.createPendingOutline("work", "新大纲", 0); assertSelected(service);
        service.acceptOutline("work", 2); assertSelected(service);
        assertEquals(1, service.getCurrentPlatformSelection("work").acceptedOutlineVersion());
        assertEquals(2, service.getCurrentAcceptedOutline("work").version());
    }
    @Test void switchingKeepsHistoryAndDoesNotAffectAnotherWork() throws IOException {
        var service = accepted(new Store());
        first(service);
        service.selectPlatformIfUnchanged("work", service.getOutlineHistory("work"), 1,
                selection("work", 2, "zhihu_yanxuan_male", 1));
        assertEquals(List.of("zhihu_yanxuan_female", "zhihu_yanxuan_male"),
                service.getPlatformSelections("work").stream().map(PlatformSelection::profileId).toList());
        assertNull(service.getCurrentPlatformSelection("other"));
    }
    @Test void selectionCannotBeFiledUnderAnotherWork() throws IOException {
        var service = accepted(new Store());
        assertThrows(IllegalArgumentException.class, () -> service.selectPlatformIfUnchanged("work", service.getOutlineHistory("work"), 0,
                selection("other", 1, "zhihu_yanxuan", 1)));
        assertNull(service.getCurrentPlatformSelection("work"));
    }
    void assertSelected(WritingSnapshotService service) {
        assertEquals("zhihu_yanxuan_female", service.getCurrentPlatformSelection("work").profileId());
        assertEquals(1, service.getPlatformSelections("work").size());
    }
}
