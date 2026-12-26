package com.shinianjava.writing.candidate.storage;

import com.shinianjava.writing.candidate.CandidateStatus;
import com.shinianjava.writing.candidate.StoryCandidate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FileCandidateStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void savedCandidatesShouldBeLoadedByNewStore()
            throws IOException {

        Path file = tempDir.resolve("candidates.json");

        StoryCandidate candidate = new StoryCandidate(
                "candidate-1",
                "story-1",
                2,
                "合并后的标题",
                "新开头，新结尾",
                CandidateStatus.PENDING
        );

        // 第一个对象负责保存
        FileCandidateStore writer = new FileCandidateStore(file.toString());

        writer.save(Map.of(candidate.id(), candidate));

        // 新建对象，从同一文件读取
        FileCandidateStore reader = new FileCandidateStore(file.toString());

        Map<String, StoryCandidate> loaded = reader.load();

        assertEquals(1, loaded.size());
        assertEquals(candidate, loaded.get(candidate.id()));
    }
}
