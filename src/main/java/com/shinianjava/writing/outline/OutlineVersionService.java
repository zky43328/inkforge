package com.shinianjava.writing.outline;

import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;

import com.shinianjava.writing.work.Work;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 大纲版本的业务门面，确保作品存在，并将状态保存到统一写作快照。
 */
@Service
public class OutlineVersionService {

    private final WorkService workService;
    private final WritingSnapshotService snapshotService;

    public OutlineVersionService(
            WorkService workService, WritingSnapshotService snapshotService) {
        this.workService = workService;
        this.snapshotService = snapshotService;
    }

    public OutlineVersion createPending(
            String workId, String content, int sourceMessageIndex) {
        requireWork(workId);
        try {
            return snapshotService.createPendingOutline(
                    workId, content, sourceMessageIndex);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (java.io.IOException e) {
            throw persistenceFailure(e);
        }
    }

    public OutlineVersion accept(String workId, int version) {
        requireWork(workId);
        try {
            return snapshotService.acceptOutline(workId, version);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        } catch (java.io.IOException e) {
            throw persistenceFailure(e);
        }
    }

    public OutlineVersion getCurrentAccepted(String workId) {
        requireWork(workId);
        return snapshotService.getCurrentAcceptedOutline(workId);
    }

    public OutlineVersion getLatestPending(String workId) {
        requireWork(workId);
        return snapshotService.getLatestPendingOutline(workId);
    }

    public List<OutlineVersion> getHistory(String workId) {
        requireWork(workId);
        return snapshotService.getOutlineHistory(workId);
    }

    public OutlineReviewSnapshot freezeReview(String workId) {
        return new OutlineReviewSnapshot(workId, getHistory(workId));
    }

    public void requireUnchanged(OutlineReviewSnapshot basis) {
        requireWork(basis.workId());
        try {
            snapshotService.requireOutlineHistoryUnchanged(basis.workId(), basis.history());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        }
    }

    /** 调用方已持有要求和会话锁；这里把大纲检查保护延续到解释追加完成。 */
    public <T> T commitIfUnchanged(OutlineReviewSnapshot basis, java.util.function.Supplier<T> commit) {
        requireWork(basis.workId());
        try {
            return snapshotService.commitIfOutlineHistoryUnchanged(basis.workId(), basis.history(), commit);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        }
    }

    public OutlineVersion acceptIfUnchanged(OutlineReviewSnapshot basis) {
        requireWork(basis.workId());
        try {
            if (basis.pendingTarget() == null) {
                throw new IllegalStateException("冻结依据中没有可采用的待审大纲");
            }
            return snapshotService.acceptOutlineIfUnchanged(
                    basis.workId(), basis.history(), basis.pendingTarget().version());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        } catch (java.io.IOException e) {
            throw persistenceFailure(e);
        }
    }

    public OutlineVersion createPendingIfUnchanged(
            OutlineReviewSnapshot basis, String content, int sourceMessageIndex) {
        requireWork(basis.workId());
        try {
            return snapshotService.createPendingOutlineIfUnchanged(
                    basis.workId(), basis.history(), content, sourceMessageIndex);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        } catch (java.io.IOException e) {
            throw persistenceFailure(e);
        }
    }

    private void requireWork(String workId) {
        Work work = workId == null ? null : workService.getById(workId);
        if (work == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
    }

    private static ResponseStatusException persistenceFailure(java.io.IOException e) {
        return new ResponseStatusException(
                HttpStatus.INTERNAL_SERVER_ERROR, "大纲快照保存失败", e);
    }
}
