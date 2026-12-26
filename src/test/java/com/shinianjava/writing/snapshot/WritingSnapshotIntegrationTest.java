package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.candidate.CandidateStatus;
import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.candidate.StoryCandidate;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.candidate.CandidateService;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.story.StoryService;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class WritingSnapshotIntegrationTest {

    private static final Path SNAPSHOT_FILE;

    static {
        try {
            SNAPSHOT_FILE = Files.createTempDirectory("shinian-snapshot-it-")
                    .resolve("writing-snapshot.json");
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void snapshotPath(DynamicPropertyRegistry registry) {
        registry.add("storage.snapshot-file", SNAPSHOT_FILE::toString);
    }

    @Autowired
    private StoryService storyService;

    @Autowired
    private CandidateService candidateService;

    @Autowired
    private WorkService workService;

    @Autowired
    private OutlineVersionService outlineVersionService;

    @Test
    void springServicesPersistStoryAndCandidateTogether() throws Exception {
        Story story = storyService.create("集成测试作品", "第一版正文");
        StoryCandidate candidate = candidateService.create(
                story.id(), "候选标题", "候选正文");

        StoryCandidate accepted = candidateService.accept(candidate.id());

        WritingSnapshot persisted =
                new FileWritingSnapshotStore(SNAPSHOT_FILE.toString()).load();

        assertEquals("候选正文",
                persisted.storyDate().stories().get(story.id()).content());
        assertEquals(CandidateStatus.ACCEPTED,
                accepted.status());
        assertEquals(CandidateStatus.ACCEPTED,
                persisted.candidates().get(candidate.id()).status());

        WritingSnapshotService reloaded = new WritingSnapshotService(
                new FileWritingSnapshotStore(SNAPSHOT_FILE.toString()));

        assertEquals("候选正文",
                reloaded.current().storyDate().stories().get(story.id()).content());
        assertEquals(CandidateStatus.ACCEPTED,
                reloaded.current().candidates().get(candidate.id()).status());
    }

    @Test
    void springServicesPersistOutlineHistoryInTheSameSnapshot() throws Exception {
        Work work = workService.create("大纲持久化测试灵感");

        var pending = outlineVersionService.createPending(
                work.id(), "第一版待审大纲", 2);
        var accepted = outlineVersionService.accept(work.id(), pending.version());

        WritingSnapshot persisted =
                new FileWritingSnapshotStore(SNAPSHOT_FILE.toString()).load();
        assertEquals(OutlineVersionStatus.ACCEPTED, accepted.status());
        assertEquals(OutlineVersionStatus.ACCEPTED,
                persisted.outlines().get(work.id()).get(0).status());

        WritingSnapshotService reloaded = new WritingSnapshotService(
                new FileWritingSnapshotStore(SNAPSHOT_FILE.toString()));
        assertEquals(accepted, reloaded.getOutlineHistory(work.id()).get(0));
    }
}
