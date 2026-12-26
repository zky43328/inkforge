package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.candidate.CandidateStatus;
import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.candidate.StoryCandidate;
import com.shinianjava.writing.story.StoryVersion;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FileWritingSnapshotStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void missingFileLoadsEmptySnapshot() throws IOException {
        assertEquals(new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of()),
                new FileWritingSnapshotStore(tempDir.resolve("missing.json").toString()).load());
    }

    @Test
    void savedSnapshotReloadsStoryVersionsAndAcceptedCandidateTogether() throws IOException {
        Path file = tempDir.resolve("nested/writing.json");
        WritingSnapshot expected = accepted();
        new FileWritingSnapshotStore(file.toString()).save(expected);
        WritingSnapshot actual = new FileWritingSnapshotStore(file.toString()).load();
        assertEquals(expected, actual);
        assertEquals("候选正文", actual.storyDate().stories().get("story-1").content());
        assertEquals(2, actual.storyDate().versions().get("story-1").size());
        assertEquals(CandidateStatus.ACCEPTED, actual.candidates().get("candidate-1").status());
        assertOnlyFile(file);
    }

    @Test
    void replacingExistingSnapshotReloadsOnlyTheCompleteNewState() throws IOException {
        Path file = tempDir.resolve("writing.json");
        FileWritingSnapshotStore store = new FileWritingSnapshotStore(file.toString());
        store.save(pending());
        assertEquals(pending(), new FileWritingSnapshotStore(file.toString()).load());
        store.save(accepted());
        assertEquals(accepted(), new FileWritingSnapshotStore(file.toString()).load());
        assertOnlyFile(file);
    }

    @Test
    void savedSnapshotReloadsOutlineHistoryTogetherWithStoriesAndCandidates() throws IOException {
        Path file = tempDir.resolve("writing-with-outline.json");
        OutlineVersion outline = new OutlineVersion(
                "work-1", 1, "待审大纲", OutlineVersionStatus.PENDING_REVIEW, 3);
        WritingSnapshot expected = new WritingSnapshot(
                pending().storyDate(), pending().candidates(),
                Map.of("work-1", List.of(outline)));

        new FileWritingSnapshotStore(file.toString()).save(expected);

        WritingSnapshot actual = new FileWritingSnapshotStore(file.toString()).load();
        assertEquals(expected, actual);
        assertEquals(outline, actual.outlines().get("work-1").get(0));
    }

    @Test
    void legacySnapshotWithoutOutlineFieldLoadsWithEmptyOutlineMap() throws IOException {
        Path file = tempDir.resolve("legacy-writing.json");
        Files.writeString(file, """
                {"storyDate":{"stories":{},"versions":{}},"candidates":{}}
                """);

        WritingSnapshot actual = new FileWritingSnapshotStore(file.toString()).load();

        assertTrue(actual.outlines().isEmpty());
    }

    @Test
    void partialTemporaryWriteFailurePreservesOldFileAndRemovesTemporaryFile() throws IOException {
        Path file = tempDir.resolve("writing.json");
        new FileWritingSnapshotStore(file.toString()).save(pending());
        byte[] before = Files.readAllBytes(file);
        FileWritingSnapshotStore failing = new FileWritingSnapshotStore(file.toString()) {
            @Override
            protected void writeTemporaryFile(Path temporary, String json) throws IOException {
                Files.writeString(temporary, "{\"storyDate\":");
                throw new IOException("测试：临时文件只写入一部分就失败");
            }
        };
        IOException failure = assertThrows(IOException.class, () -> failing.save(accepted()));
        assertEquals("测试：临时文件只写入一部分就失败", failure.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(pending(), new FileWritingSnapshotStore(file.toString()).load());
        assertOnlyFile(file);
    }

    @Test
    void failedReplacementRemovesTemporaryFileAndPreservesTargetDirectory() throws IOException {
        Path target = tempDir.resolve("occupied");
        Files.createDirectory(target);
        Path marker = target.resolve("keep.txt");
        Files.writeString(marker, "保留原目标");
        assertThrows(IOException.class,
                () -> new FileWritingSnapshotStore(target.toString()).save(accepted()));
        assertTrue(Files.isDirectory(target));
        assertEquals("保留原目标", Files.readString(marker));
        try (var children = Files.list(tempDir)) {
            assertEquals(List.of(target), children.toList());
        }
    }

    private void assertOnlyFile(Path file) throws IOException {
        try (var children = Files.list(file.getParent())) {
            assertEquals(List.of(file), children.toList());
        }
    }

    private WritingSnapshot pending() {
        Story story = new Story("story-1", "原标题", "原正文");
        StoryVersion first = new StoryVersion(1, story.title(), story.content());
        StoryCandidate candidate = new StoryCandidate("candidate-1", story.id(), 1,
                "候选标题", "候选正文", CandidateStatus.PENDING);
        return new WritingSnapshot(new StoryDate(Map.of(story.id(), story),
                Map.of(story.id(), List.of(first))), Map.of(candidate.id(), candidate));
    }

    private WritingSnapshot accepted() {
        WritingSnapshot original = pending();
        Story story = new Story("story-1", "候选标题", "候选正文");
        StoryVersion second = new StoryVersion(2, story.title(), story.content());
        StoryCandidate candidate = new StoryCandidate("candidate-1", story.id(), 1,
                story.title(), story.content(), CandidateStatus.ACCEPTED);
        return new WritingSnapshot(new StoryDate(Map.of(story.id(), story),
                Map.of(story.id(), List.of(original.storyDate().versions().get(story.id()).get(0), second))),
                Map.of(candidate.id(), candidate));
    }
}
