package com.shinianjava.writing.outline;

import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;

import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.writing.snapshot.WritingSnapshotStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutlineVersionServiceTest {

    private WorkService workService;
    private OutlineVersionService outlineService;
    private Work work;

    @BeforeEach
    void setUp() {
        workService = new WorkService();
        try {
            outlineService = new OutlineVersionService(workService,
                    new WritingSnapshotService(new MemoryStore()));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        work = workService.create("一个关于失忆邮递员的悬疑灵感");
    }

    @Test
    void createsPendingVersionsAndKeepsHistory() {
        OutlineVersion first = outlineService.createPending(work.id(), "第一版大纲", 2);
        OutlineVersion second = outlineService.createPending(work.id(), "第二版大纲", 4);

        assertEquals(1, first.version());
        assertEquals(OutlineVersionStatus.PENDING_REVIEW, first.status());
        assertEquals(2, second.version());
        assertEquals(second, outlineService.getLatestPending(work.id()));
        assertNull(outlineService.getCurrentAccepted(work.id()));
        assertEquals(List.of(first, second), outlineService.getHistory(work.id()));
    }

    @Test
    void acceptsLatestPendingAndMakesItCurrentFormalOutline() {
        OutlineVersion pending = outlineService.createPending(work.id(), "待审大纲", 3);

        OutlineVersion accepted = outlineService.accept(work.id(), pending.version());

        assertEquals(OutlineVersionStatus.ACCEPTED, accepted.status());
        assertEquals(accepted, outlineService.getCurrentAccepted(work.id()));
        assertNull(outlineService.getLatestPending(work.id()));
        assertEquals(1, outlineService.getHistory(work.id()).size());
    }

    @Test
    void acceptingNewPendingOutlineSupersedesOldFormalVersionButKeepsHistory() {
        OutlineVersion first = outlineService.createPending(work.id(), "第一版大纲", 1);
        outlineService.accept(work.id(), first.version());
        OutlineVersion second = outlineService.createPending(work.id(), "第二版大纲", 5);

        outlineService.accept(work.id(), second.version());

        List<OutlineVersion> history = outlineService.getHistory(work.id());
        assertEquals(OutlineVersionStatus.SUPERSEDED, history.get(0).status());
        assertEquals(OutlineVersionStatus.ACCEPTED, history.get(1).status());
        assertEquals(second.version(), outlineService.getCurrentAccepted(work.id()).version());
    }

    @Test
    void onlyLatestPendingOutlineCanBeAccepted() {
        OutlineVersion first = outlineService.createPending(work.id(), "第一版大纲", 1);
        outlineService.createPending(work.id(), "第二版大纲", 2);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> outlineService.accept(work.id(), first.version()));

        assertEquals(409, exception.getStatusCode().value());
        assertEquals(OutlineVersionStatus.PENDING_REVIEW,
                outlineService.getHistory(work.id()).get(0).status());
    }

    @Test
    void rejectsUnknownWorkAndInvalidOutline() {
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> outlineService.createPending("missing", "大纲", 0))
                .getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> outlineService.createPending(work.id(), "  ", 0))
                .getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> outlineService.createPending(work.id(), "大纲", -1))
                .getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> outlineService.accept(work.id(), 1))
                .getStatusCode().value());
    }

    private static final class MemoryStore implements WritingSnapshotStore {
        private WritingSnapshot snapshot = new WritingSnapshot(
                new StoryDate(Map.of(), Map.of()), Map.of());

        @Override
        public WritingSnapshot load() {
            return snapshot;
        }

        @Override
        public void save(WritingSnapshot snapshot) {
            this.snapshot = snapshot;
        }
    }
}
