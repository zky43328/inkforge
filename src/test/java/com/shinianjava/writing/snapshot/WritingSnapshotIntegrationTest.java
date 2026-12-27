package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 快照持久化集成测试（大纲历史）。旧 story/candidate 练习链路已下线，此处仅保留大纲快照覆盖。 */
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
    private WorkService workService;

    @Autowired
    private OutlineVersionService outlineVersionService;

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
