package com.shinianjava.writing.outline.storage;

import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.snapshot.SnapshotState;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件模式（无数据库）下的大纲/平台仓储：基于共享 {@link SnapshotState} 的整份快照读写，
 * 与旧 {@code WritingSnapshotService} 内的 else 分支逻辑完全一致。
 * MySQL profile 下不注册，改由 {@link MySqlOutlineStore} 提供实现。
 */
@Component
@Profile("!mysql")
public class FileOutlineRepository implements OutlineRepository {

    private final SnapshotState state;

    public FileOutlineRepository(SnapshotState state) {
        this.state = state;
    }

    @Override
    public List<OutlineVersion> history(String workId) {
        synchronized (state) {
            List<OutlineVersion> history = state.current().outlines().get(workId);
            return history == null ? List.of() : List.copyOf(history);
        }
    }

    @Override
    public OutlineVersion accepted(String workId) {
        synchronized (state) {
            List<OutlineVersion> history = history(workId);
            for (int index = history.size() - 1; index >= 0; index--) {
                OutlineVersion item = history.get(index);
                if (item.status() == OutlineVersionStatus.ACCEPTED) return item;
            }
            return null;
        }
    }

    @Override
    public OutlineVersion pending(String workId) {
        synchronized (state) {
            List<OutlineVersion> history = history(workId);
            for (int index = history.size() - 1; index >= 0; index--) {
                OutlineVersion item = history.get(index);
                if (item.status() == OutlineVersionStatus.ACCEPTED) return null;
                if (item.status() == OutlineVersionStatus.PENDING_REVIEW) return item;
            }
            return null;
        }
    }

    @Override
    public void requireUnchanged(String workId, List<OutlineVersion> expectedHistory) {
        synchronized (state) {
            if (!history(workId).equals(expectedHistory)) {
                throw new IllegalStateException("大纲审阅依据已变化，请重新查看后再审阅");
            }
        }
    }

    @Override
    public <T> T guard(String workId, List<OutlineVersion> expectedHistory,
                       java.util.function.Supplier<T> commit) {
        synchronized (state) {
            requireUnchanged(workId, expectedHistory);
            return commit.get();
        }
    }

    @Override
    public OutlineVersion create(String workId, String content, int sourceMessageIndex) throws IOException {
        synchronized (state) {
            if (content == null || content.isBlank()) throw new IllegalArgumentException("大纲内容不能为空");
            if (sourceMessageIndex < 0) throw new IllegalArgumentException("来源消息下标不能小于 0");
            List<OutlineVersion> oldHistory = history(workId);
            int nextVersion = oldHistory.isEmpty() ? 1 : oldHistory.get(oldHistory.size() - 1).version() + 1;
            OutlineVersion pending = new OutlineVersion(
                    workId, nextVersion, content, OutlineVersionStatus.PENDING_REVIEW, sourceMessageIndex);
            Map<String, List<OutlineVersion>> outlines = copyOutlines(state.current().outlines());
            List<OutlineVersion> nextHistory = new ArrayList<>(oldHistory);
            nextHistory.add(pending);
            outlines.put(workId, nextHistory);
            publish(state.current(), outlines, state.current().platformSelections());
            return pending;
        }
    }

    @Override
    public OutlineVersion createIfUnchanged(String workId, List<OutlineVersion> expectedHistory,
                                            String content, int sourceMessageIndex) throws IOException {
        synchronized (state) {
            requireUnchanged(workId, expectedHistory);
            return create(workId, content, sourceMessageIndex);
        }
    }

    @Override
    public OutlineVersion accept(String workId, int version) throws IOException {
        synchronized (state) {
            List<OutlineVersion> oldHistory = history(workId);
            int targetIndex = findIndex(oldHistory, version);
            if (targetIndex < 0) throw new IllegalArgumentException("大纲版本不存在");
            OutlineVersion target = oldHistory.get(targetIndex);
            if (target.status() != OutlineVersionStatus.PENDING_REVIEW) {
                throw new IllegalStateException("只有待审大纲可以采用");
            }
            if (targetIndex != latestPendingIndex(oldHistory)) {
                throw new IllegalStateException("只能采用最新待审大纲");
            }
            List<OutlineVersion> nextHistory = new ArrayList<>(oldHistory.size());
            for (OutlineVersion item : oldHistory) {
                OutlineVersion next = item;
                if (item.status() == OutlineVersionStatus.ACCEPTED) {
                    next = copyWithStatus(item, OutlineVersionStatus.SUPERSEDED);
                }
                if (item.version() == version) {
                    next = copyWithStatus(item, OutlineVersionStatus.ACCEPTED);
                }
                nextHistory.add(next);
            }
            Map<String, List<OutlineVersion>> outlines = copyOutlines(state.current().outlines());
            outlines.put(workId, nextHistory);
            publish(state.current(), outlines, state.current().platformSelections());
            return nextHistory.get(targetIndex);
        }
    }

    @Override
    public OutlineVersion acceptIfUnchanged(String workId, List<OutlineVersion> expectedHistory, int version)
            throws IOException {
        synchronized (state) {
            requireUnchanged(workId, expectedHistory);
            return accept(workId, version);
        }
    }

    @Override
    public List<PlatformSelection> selections(String workId) {
        synchronized (state) {
            return state.current().platformSelections().getOrDefault(workId, List.of());
        }
    }

    @Override
    public PlatformSelection selection(String workId) {
        synchronized (state) {
            List<PlatformSelection> history = selections(workId);
            return history.isEmpty() ? null : history.get(history.size() - 1);
        }
    }

    @Override
    public PlatformSelection selectIfUnchanged(String workId, List<OutlineVersion> expectedHistory,
                                               long expectedRevision, PlatformSelection proposed) throws IOException {
        synchronized (state) {
            if (proposed == null || !workId.equals(proposed.workId())) {
                throw new IllegalArgumentException("平台选择归属不一致");
            }
            requireUnchanged(workId, expectedHistory);
            OutlineVersion accepted = accepted(workId);
            PlatformSelection previous = selection(workId);
            long revision = previous == null ? 0 : previous.revision();
            if (accepted == null || proposed.acceptedOutlineVersion() != accepted.version()
                    || expectedRevision != revision || proposed.revision() != revision + 1) {
                throw new IllegalStateException("平台选择依据已变化或尚未采用大纲");
            }
            List<PlatformSelection> history = new ArrayList<>(selections(workId));
            history.add(proposed);
            Map<String, List<PlatformSelection>> selections = new HashMap<>(state.current().platformSelections());
            selections.put(workId, history);
            publish(state.current(), state.current().outlines(), selections);
            return proposed;
        }
    }

    private void publish(WritingSnapshot current, Map<String, List<OutlineVersion>> outlines,
                         Map<String, List<PlatformSelection>> selections) throws IOException {
        state.publish(new WritingSnapshot(current.storyDate(), current.candidates(), outlines, selections));
    }

    private static Map<String, List<OutlineVersion>> copyOutlines(Map<String, List<OutlineVersion>> outlines) {
        Map<String, List<OutlineVersion>> copied = new HashMap<>();
        for (var entry : outlines.entrySet()) {
            copied.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return copied;
    }

    private static int findIndex(List<OutlineVersion> history, int version) {
        for (int index = 0; index < history.size(); index++) {
            if (history.get(index).version() == version) return index;
        }
        return -1;
    }

    private static int latestPendingIndex(List<OutlineVersion> history) {
        for (int index = history.size() - 1; index >= 0; index--) {
            if (history.get(index).status() == OutlineVersionStatus.ACCEPTED) return -1;
            if (history.get(index).status() == OutlineVersionStatus.PENDING_REVIEW) return index;
        }
        return -1;
    }

    private static OutlineVersion copyWithStatus(OutlineVersion item, OutlineVersionStatus status) {
        return new OutlineVersion(item.workId(), item.version(), item.content(), status, item.sourceMessageIndex());
    }
}
