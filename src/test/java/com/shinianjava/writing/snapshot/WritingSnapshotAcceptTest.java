package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.candidate.CandidateStatus;
import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.candidate.StoryCandidate;
import com.shinianjava.writing.story.StoryVersion;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WritingSnapshotAcceptTest {

    @Test
    void acceptsCandidateAsOneNewSnapshot() throws IOException {
        MemoryStore store = new MemoryStore(pending());
        WritingSnapshotService service = new WritingSnapshotService(store);

        WritingSnapshot result = service.acceptCandidate("candidate-1");

        assertEquals("候选正文", result.storyDate().stories().get("story-1").content());
        assertEquals(2, result.storyDate().versions().get("story-1").size());
        assertEquals(2, result.storyDate().versions().get("story-1").get(1).version());
        assertEquals(CandidateStatus.ACCEPTED, result.candidates().get("candidate-1").status());
        assertEquals(result, service.current());
        assertEquals(result, store.saved);
    }

    @Test
    void failedPublishLeavesAllOldPartsUnchanged() throws IOException {
        FailingStore store = new FailingStore(pending());
        WritingSnapshotService service = new WritingSnapshotService(store);
        WritingSnapshot before = service.current();

        assertThrows(IOException.class, () -> service.acceptCandidate("candidate-1"));

        assertSame(before, service.current());
        assertEquals("原正文", service.current().storyDate().stories().get("story-1").content());
        assertEquals(1, service.current().storyDate().versions().get("story-1").size());
        assertEquals(CandidateStatus.PENDING,
                service.current().candidates().get("candidate-1").status());
        assertEquals(before, store.saved);
    }

    @Test
    void rejectsOutdatedCandidateWithoutCallingStoreOrChangingCurrent() throws IOException {
        WritingSnapshot snapshot = pending();
        Story latestStory = new Story("story-1", "最新标题", "最新正文");
        WritingSnapshot outdated = new WritingSnapshot(
                new StoryDate(Map.of(latestStory.id(), latestStory),
                        Map.of(latestStory.id(), List.of(
                                new StoryVersion(1, "原标题", "原正文"),
                                new StoryVersion(2, "最新标题", "最新正文")))),
                snapshot.candidates());
        MemoryStore store = new MemoryStore(outdated);
        WritingSnapshotService service = new WritingSnapshotService(store);

        assertThrows(IllegalStateException.class,
                () -> service.acceptCandidate("candidate-1"));
        assertEquals(outdated, service.current());
        assertEquals(0, store.saveCalls);
    }

    @Test
    void rejectsMissingAndAlreadyAcceptedCandidates() throws IOException {
        MemoryStore missingStore = new MemoryStore(pending());
        WritingSnapshotService missingService = new WritingSnapshotService(missingStore);
        assertThrows(IllegalArgumentException.class,
                () -> missingService.acceptCandidate("missing"));
        assertEquals(0, missingStore.saveCalls);

        StoryCandidate accepted = new StoryCandidate("candidate-1", "story-1", 1,
                "候选标题", "候选正文", CandidateStatus.ACCEPTED);
        WritingSnapshot alreadyAccepted = new WritingSnapshot(
                pending().storyDate(), Map.of(accepted.id(), accepted));
        MemoryStore acceptedStore = new MemoryStore(alreadyAccepted);
        WritingSnapshotService acceptedService = new WritingSnapshotService(acceptedStore);
        assertThrows(IllegalStateException.class,
                () -> acceptedService.acceptCandidate("candidate-1"));
        assertEquals(0, acceptedStore.saveCalls);
    }

    private static class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved;
        int saveCalls;

        MemoryStore(WritingSnapshot initial) {
            saved = initial;
        }

        @Override
        public WritingSnapshot load() {
            return saved;
        }

        @Override
        public void save(WritingSnapshot snapshot) throws IOException {
            saveCalls++;
            saved = snapshot;
        }
    }

    private static class FailingStore extends MemoryStore {
        FailingStore(WritingSnapshot initial) {
            super(initial);
        }

        @Override
        public void save(WritingSnapshot snapshot) throws IOException {
            saveCalls++;
            throw new IOException("测试：统一快照保存失败");
        }
    }

    private static WritingSnapshot pending() {
        Story story = new Story("story-1", "原标题", "原正文");
        StoryVersion first = new StoryVersion(1, story.title(), story.content());
        StoryCandidate candidate = new StoryCandidate("candidate-1", story.id(), 1,
                "候选标题", "候选正文", CandidateStatus.PENDING);
        return new WritingSnapshot(new StoryDate(Map.of(story.id(), story),
                Map.of(story.id(), List.of(first))), Map.of(candidate.id(), candidate));
    }
}
