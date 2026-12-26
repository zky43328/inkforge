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

class WritingSnapshotServiceTest {

    @Test
    void publishesInMemoryOnlyAfterStoreSaveSucceeds() throws IOException {
        MemoryStore store = new MemoryStore(pending());
        WritingSnapshotService service = new WritingSnapshotService(store);

        service.publish(accepted());

        assertEquals(accepted(), service.current());
        assertEquals(accepted(), store.saved);
    }

    @Test
    void failedSaveLeavesCurrentAndPersistedSnapshotsUnchanged() throws IOException {
        FailingStore store = new FailingStore(pending());
        WritingSnapshotService service = new WritingSnapshotService(store);
        WritingSnapshot before = service.current();

        IOException error = assertThrows(IOException.class,
                () -> service.publish(accepted()));

        assertEquals("测试：统一快照保存失败", error.getMessage());
        assertSame(before, service.current());
        assertEquals(pending(), store.saved);
    }

    @Test
    void nullSnapshotIsRejectedBeforeCallingStore() throws IOException {
        CountingStore store = new CountingStore(pending());
        WritingSnapshotService service = new WritingSnapshotService(store);

        assertThrows(IllegalArgumentException.class, () -> service.publish(null));
        assertEquals(0, store.saveCalls);
        assertEquals(pending(), service.current());
    }

    private static class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved;

        MemoryStore(WritingSnapshot initial) {
            this.saved = initial;
        }

        @Override
        public WritingSnapshot load() {
            return saved;
        }

        @Override
        public void save(WritingSnapshot snapshot) throws IOException {
            saved = snapshot;
        }
    }

    private static class CountingStore extends MemoryStore {
        int saveCalls;

        CountingStore(WritingSnapshot initial) {
            super(initial);
        }

        @Override
        public void save(WritingSnapshot snapshot) throws IOException {
            saveCalls++;
            super.save(snapshot);
        }
    }

    private static class FailingStore extends MemoryStore {
        FailingStore(WritingSnapshot initial) {
            super(initial);
        }

        @Override
        public void save(WritingSnapshot snapshot) throws IOException {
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

    private static WritingSnapshot accepted() {
        WritingSnapshot before = pending();
        Story story = new Story("story-1", "候选标题", "候选正文");
        StoryVersion second = new StoryVersion(2, story.title(), story.content());
        StoryCandidate candidate = new StoryCandidate("candidate-1", story.id(), 1,
                story.title(), story.content(), CandidateStatus.ACCEPTED);
        return new WritingSnapshot(new StoryDate(Map.of(story.id(), story),
                Map.of(story.id(), List.of(before.storyDate().versions().get(story.id()).get(0), second))),
                Map.of(candidate.id(), candidate));
    }
}
