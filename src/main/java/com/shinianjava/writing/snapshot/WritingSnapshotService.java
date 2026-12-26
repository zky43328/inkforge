package com.shinianjava.writing.snapshot;

import org.springframework.beans.factory.annotation.Autowired;

import com.shinianjava.writing.candidate.CandidateReview;
import com.shinianjava.writing.candidate.CandidateStatus;
import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.candidate.StoryCandidate;
import com.shinianjava.writing.story.StoryVersion;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.platform.PlatformSelection;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WritingSnapshotService {
    // MySQL delegates use database transactions; only the in-memory fallback holds this monitor.
    private com.shinianjava.writing.outline.storage.MySqlOutlineStore database;
    @Autowired(required=false)
    public void useDatabase(com.shinianjava.writing.outline.storage.MySqlOutlineStore database){this.database=database;}

    private final WritingSnapshotStore store;
    private WritingSnapshot current;

    public WritingSnapshotService(WritingSnapshotStore store) throws IOException {
        this.store = store;
        this.current = store.load();
    }

    public synchronized WritingSnapshot current() { return current; }

    public synchronized void publish(WritingSnapshot next) throws IOException {
        if (next == null) throw new IllegalArgumentException("快照不能为空");
        store.save(next);
        current = next;
    }

    public synchronized Story createStory(String title, String content) throws IOException {
        String id = UUID.randomUUID().toString();
        Story story = new Story(id, title, content);
        Map<String, Story> stories = copyStories(current.storyDate());
        Map<String, List<StoryVersion>> versions = copyVersions(current.storyDate());
        stories.put(id, story);
        versions.put(id, new ArrayList<>(List.of(new StoryVersion(1, title, content))));
        publish(new WritingSnapshot(new StoryDate(stories, versions),
                current.candidates(), current.outlines(), current.platformSelections()));
        return story;
    }

    public synchronized Story getStory(String id) {
        return current.storyDate().stories().get(id);
    }

    public synchronized List<Story> getStories() {
        return List.copyOf(current.storyDate().stories().values());
    }

    public synchronized List<StoryVersion> getVersions(String id) {
        List<StoryVersion> history = current.storyDate().versions().get(id);
        return history == null ? List.of() : List.copyOf(history);
    }

    public synchronized StoryVersion getVersion(String id, int version) {
        for (StoryVersion item : getVersions(id)) {
            if (item.version() == version) return item;
        }
        return null;
    }

    public synchronized Story updateStory(String id, String title, String content)
            throws IOException {
        Story oldStory = getStory(id);
        if (oldStory == null) return null;

        List<StoryVersion> oldHistory = current.storyDate().versions().get(id);
        List<StoryVersion> newHistory = oldHistory == null
                ? new ArrayList<>(List.of(new StoryVersion(
                        1, oldStory.title(), oldStory.content())))
                : new ArrayList<>(oldHistory);
        int nextVersion = newHistory.get(newHistory.size() - 1).version() + 1;
        Story updated = new Story(id, title, content);
        newHistory.add(new StoryVersion(nextVersion, title, content));

        Map<String, Story> stories = copyStories(current.storyDate());
        Map<String, List<StoryVersion>> versions = copyVersions(current.storyDate());
        stories.put(id, updated);
        versions.put(id, newHistory);
        publish(new WritingSnapshot(new StoryDate(stories, versions),
                current.candidates(), current.outlines(), current.platformSelections()));
        return updated;
    }

    public synchronized Story updateIfVersion(
            String id, int expectedVersion, String title, String content)
            throws IOException {
        Story story = getStory(id);
        if (story == null) return null;
        List<StoryVersion> history = getVersions(id);
        if (history.isEmpty()) throw new IllegalStateException("作品版本历史不存在");
        int currentVersion = history.get(history.size() - 1).version();
        if (currentVersion != expectedVersion) {
            throw new IllegalStateException("作品已更新，请基于最新版本重新生成候选");
        }
        return updateStory(id, title, content);
    }

    public synchronized Story restoreStory(String id, int version) throws IOException {
        StoryVersion selected = getVersion(id, version);
        return selected == null ? null : updateStory(id, selected.title(), selected.content());
    }

    public synchronized StoryCandidate createCandidate(
            String storyId, String title, String content) throws IOException {
        if (getStory(storyId) == null) return null;
        List<StoryVersion> history = getVersions(storyId);
        if (history.isEmpty()) throw new IllegalStateException("作品版本历史不存在");
        int baseVersion = history.get(history.size() - 1).version();
        StoryCandidate candidate = new StoryCandidate(
                UUID.randomUUID().toString(), storyId, baseVersion, title, content,
                CandidateStatus.PENDING);
        Map<String, StoryCandidate> candidates = new HashMap<>(current.candidates());
        candidates.put(candidate.id(), candidate);
        publish(new WritingSnapshot(current.storyDate(), candidates, current.outlines(), current.platformSelections()));
        return candidate;
    }

    public synchronized StoryCandidate getCandidate(String id) {
        return current.candidates().get(id);
    }

    public synchronized StoryCandidate rejectCandidate(String id) throws IOException {
        StoryCandidate candidate = getCandidate(id);
        if (candidate == null) return null;
        if (candidate.status() != CandidateStatus.PENDING) {
            throw new IllegalStateException("只有待审阅候选可以拒绝");
        }
        StoryCandidate rejected = new StoryCandidate(
                candidate.id(), candidate.storyId(), candidate.baseVersion(),
                candidate.title(), candidate.content(), CandidateStatus.REJECTED);
        Map<String, StoryCandidate> candidates = new HashMap<>(current.candidates());
        candidates.put(id, rejected);
        publish(new WritingSnapshot(current.storyDate(), candidates, current.outlines(), current.platformSelections()));
        return rejected;
    }

    public synchronized WritingSnapshot acceptCandidate(String candidateId)
            throws IOException {
        StoryCandidate candidate = getCandidate(candidateId);
        if (candidate == null) throw new IllegalArgumentException("候选不存在");
        if (candidate.status() != CandidateStatus.PENDING) {
            throw new IllegalStateException("只有待审阅候选可以接受");
        }

        Story story = getStory(candidate.storyId());
        List<StoryVersion> oldHistory = current.storyDate().versions()
                .get(candidate.storyId());
        if (story == null || oldHistory == null || oldHistory.isEmpty()) {
            throw new IllegalStateException("候选对应的作品或历史不存在");
        }

        StoryVersion latest = oldHistory.get(oldHistory.size() - 1);
        if (latest.version() != candidate.baseVersion()) {
            throw new IllegalStateException("候选已经过期");
        }

        Map<String, Story> stories = copyStories(current.storyDate());
        Map<String, List<StoryVersion>> versions = copyVersions(current.storyDate());
        Map<String, StoryCandidate> candidates = new HashMap<>(current.candidates());
        stories.put(story.id(), new Story(
                story.id(), candidate.title(), candidate.content()));

        List<StoryVersion> nextHistory = new ArrayList<>(oldHistory);
        nextHistory.add(new StoryVersion(
                latest.version() + 1, candidate.title(), candidate.content()));
        versions.put(story.id(), nextHistory);

        StoryCandidate accepted = new StoryCandidate(
                candidate.id(), candidate.storyId(), candidate.baseVersion(),
                candidate.title(), candidate.content(), CandidateStatus.ACCEPTED);
        candidates.put(candidateId, accepted);

        publish(new WritingSnapshot(new StoryDate(stories, versions),
                candidates, current.outlines(), current.platformSelections()));
        return current;
    }

    public synchronized StoryCandidate acceptCandidateResult(String candidateId) throws IOException {
        WritingSnapshot snapshot = acceptCandidate(candidateId);
        return snapshot.candidates().get(candidateId);
    }

    public synchronized CandidateReview getReview(String id) {
        StoryCandidate candidate = getCandidate(id);
        if (candidate == null) return null;

        List<StoryVersion> history = getVersions(candidate.storyId());
        StoryVersion base = null;
        for (StoryVersion version : history) {
            if (version.version() == candidate.baseVersion()) {
                base = version;
                break;
            }
        }
        if (base == null) throw new IllegalStateException("候选对应的基稿不存在");

        StoryVersion currentStory = history.get(history.size() - 1);
        boolean outdated = candidate.status() == CandidateStatus.PENDING
                && currentStory.version() != candidate.baseVersion();
        return new CandidateReview(candidate, base, currentStory, outdated);
    }

    public synchronized StoryCandidate createMergedCandidate(
            String candidateId, int expectedVersion, String title, String content)
            throws IOException {
        StoryCandidate original = getCandidate(candidateId);
        if (original == null) return null;
        if (original.status() != CandidateStatus.PENDING) {
            throw new IllegalStateException("只有待审阅候选可以继续合并");
        }

        List<StoryVersion> history = getVersions(original.storyId());
        if (history.isEmpty()) throw new IllegalStateException("作品版本历史不存在");
        StoryVersion currentStory = history.get(history.size() - 1);
        if (currentStory.version() != expectedVersion) {
            throw new IllegalStateException("作品已更新，请重新查看当前稿后再合并");
        }

        StoryCandidate merged = new StoryCandidate(
                UUID.randomUUID().toString(), original.storyId(), expectedVersion,
                title, content, CandidateStatus.PENDING);
        Map<String, StoryCandidate> candidates = new HashMap<>(current.candidates());
        candidates.put(merged.id(), merged);
        publish(new WritingSnapshot(current.storyDate(), candidates, current.outlines(), current.platformSelections()));
        return merged;
    }

    public List<OutlineVersion> getOutlineHistory(String workId) {
        if(database!=null)return database.history(workId);
        synchronized(this) {
            List<OutlineVersion> history = current.outlines().get(workId);
            return history == null ? List.of() : List.copyOf(history);
        }
    }

    public void requireOutlineHistoryUnchanged(
            String workId, List<OutlineVersion> expectedHistory) {
        if(database!=null){database.guard(workId,expectedHistory,()->null);return;}
        synchronized(this) {
            if (!getOutlineHistory(workId).equals(expectedHistory)) {
                throw new IllegalStateException("大纲审阅依据已变化，请重新查看后再审阅");
            }
        }
    }

    /** 大纲核对与追加解释共用短提交边界，回调中不能调用模型或获取外层锁。 */
    public <T> T commitIfOutlineHistoryUnchanged(
            String workId, List<OutlineVersion> expectedHistory, java.util.function.Supplier<T> commit) {
        if(database!=null)return database.guard(workId,expectedHistory,commit);
        synchronized(this) {
            requireOutlineHistoryUnchanged(workId, expectedHistory);
            return commit.get();
        }
    }

    public OutlineVersion acceptOutlineIfUnchanged(
            String workId, List<OutlineVersion> expectedHistory, int version)
            throws IOException {
        if(database!=null)return database.guard(workId,expectedHistory,()->database.accept(workId,version));
        synchronized(this) {
            // 检查和保存持有同一把锁；不能在门面先检查、释放锁后再调用 accept。
            requireOutlineHistoryUnchanged(workId, expectedHistory);
            return acceptOutline(workId, version);
        }
    }

    public OutlineVersion createPendingOutlineIfUnchanged(
            String workId, List<OutlineVersion> expectedHistory,
            String content, int sourceMessageIndex) throws IOException {
        if(database!=null)return database.guard(workId,expectedHistory,()->database.create(workId,content,sourceMessageIndex));
        synchronized(this) {
            requireOutlineHistoryUnchanged(workId, expectedHistory);
            return createPendingOutline(workId, content, sourceMessageIndex);
        }
    }

    public OutlineVersion getCurrentAcceptedOutline(String workId) {
        if(database!=null)return database.accepted(workId);
        synchronized(this) {
            List<OutlineVersion> history = getOutlineHistory(workId);
            for (int index = history.size() - 1; index >= 0; index--) {
                OutlineVersion item = history.get(index);
                if (item.status() == OutlineVersionStatus.ACCEPTED) return item;
            }
            return null;
        }
    }

    public OutlineVersion getLatestPendingOutline(String workId) {
        if(database!=null)return database.pending(workId);
        synchronized(this) {
            List<OutlineVersion> history = getOutlineHistory(workId);
            for (int index = history.size() - 1; index >= 0; index--) {
                OutlineVersion item = history.get(index);
                if (item.status() == OutlineVersionStatus.ACCEPTED) return null;
                if (item.status() == OutlineVersionStatus.PENDING_REVIEW) return item;
            }
            return null;
        }
    }

    public OutlineVersion createPendingOutline(
            String workId, String content, int sourceMessageIndex) throws IOException {
        if(database!=null)return database.create(workId,content,sourceMessageIndex);
        synchronized(this) {
            if (content == null || content.isBlank()) {
                throw new IllegalArgumentException("大纲内容不能为空");
            }
            if (sourceMessageIndex < 0) {
                throw new IllegalArgumentException("来源消息下标不能小于 0");
            }

            List<OutlineVersion> oldHistory = getOutlineHistory(workId);
            int nextVersion = oldHistory.isEmpty()
                    ? 1
                    : oldHistory.get(oldHistory.size() - 1).version() + 1;
            OutlineVersion pending = new OutlineVersion(
                    workId, nextVersion, content, OutlineVersionStatus.PENDING_REVIEW,
                    sourceMessageIndex);
            Map<String, List<OutlineVersion>> outlines = copyOutlines(current.outlines());
            List<OutlineVersion> nextHistory = new ArrayList<>(oldHistory);
            nextHistory.add(pending);
            outlines.put(workId, nextHistory);
            publish(new WritingSnapshot(current.storyDate(), current.candidates(), outlines, current.platformSelections()));
            return pending;
        }
    }

    public OutlineVersion acceptOutline(String workId, int version)
            throws IOException {
        if(database!=null)return database.accept(workId,version);
        synchronized(this) {
            List<OutlineVersion> oldHistory = getOutlineHistory(workId);
            int targetIndex = findOutlineVersionIndex(oldHistory, version);
            if (targetIndex < 0) {
                throw new IllegalArgumentException("大纲版本不存在");
            }
            OutlineVersion target = oldHistory.get(targetIndex);
            if (target.status() != OutlineVersionStatus.PENDING_REVIEW) {
                throw new IllegalStateException("只有待审大纲可以采用");
            }
            if (targetIndex != latestPendingOutlineIndex(oldHistory)) {
                throw new IllegalStateException("只能采用最新待审大纲");
            }

            List<OutlineVersion> nextHistory = new ArrayList<>(oldHistory.size());
            for (OutlineVersion item : oldHistory) {
                OutlineVersion next = item;
                if (item.status() == OutlineVersionStatus.ACCEPTED) {
                    next = copyOutlineWithStatus(item, OutlineVersionStatus.SUPERSEDED);
                }
                if (item.version() == version) {
                    next = copyOutlineWithStatus(item, OutlineVersionStatus.ACCEPTED);
                }
                nextHistory.add(next);
            }
            Map<String, List<OutlineVersion>> outlines = copyOutlines(current.outlines());
            outlines.put(workId, nextHistory);
            publish(new WritingSnapshot(current.storyDate(), current.candidates(), outlines, current.platformSelections()));
            return nextHistory.get(targetIndex);
        }
    }

    public List<PlatformSelection> getPlatformSelections(String workId) {
        if(database!=null)return database.selections(workId);
        synchronized(this) {
            return current.platformSelections().getOrDefault(workId, List.of());
        }
    }

    public PlatformSelection getCurrentPlatformSelection(String workId) {
        if(database!=null)return database.selection(workId);
        synchronized(this) {
            var history = getPlatformSelections(workId);
            return history.isEmpty() ? null : history.get(history.size() - 1);
        }
    }

    /** The outline and selection checks cover the same lock as the actual snapshot save. */
    public PlatformSelection selectPlatformIfUnchanged(String workId,
            List<OutlineVersion> expectedOutlineHistory, long expectedRevision, PlatformSelection proposed)
            throws IOException {
        if(database!=null)return database.select(workId,expectedOutlineHistory,expectedRevision,proposed);
        synchronized(this) {
            if (proposed == null || !workId.equals(proposed.workId()))
                throw new IllegalArgumentException("平台选择归属不一致");
            requireOutlineHistoryUnchanged(workId, expectedOutlineHistory);
            var accepted = getCurrentAcceptedOutline(workId);
            var previous = getCurrentPlatformSelection(workId);
            long revision = previous == null ? 0 : previous.revision();
            if (accepted == null || proposed.acceptedOutlineVersion() != accepted.version()
                    || expectedRevision != revision || proposed.revision() != revision + 1)
                throw new IllegalStateException("平台选择依据已变化或尚未采用大纲");
            var history = new ArrayList<>(getPlatformSelections(workId));
            history.add(proposed);
            var selections = new HashMap<>(current.platformSelections());
            selections.put(workId, history);
            publish(new WritingSnapshot(current.storyDate(), current.candidates(), current.outlines(), selections));
            return proposed;
        }
    }

    private static Map<String, Story> copyStories(StoryDate storyDate) {
        return new HashMap<>(storyDate.stories());
    }

    private static Map<String, List<StoryVersion>> copyVersions(StoryDate storyDate) {
        Map<String, List<StoryVersion>> versions = new HashMap<>();
        for (var entry : storyDate.versions().entrySet()) {
            versions.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return versions;
    }

    private static Map<String, List<OutlineVersion>> copyOutlines(
            Map<String, List<OutlineVersion>> outlines) {
        Map<String, List<OutlineVersion>> copied = new HashMap<>();
        for (var entry : outlines.entrySet()) {
            copied.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return copied;
    }

    private static int findOutlineVersionIndex(
            List<OutlineVersion> history, int version) {
        for (int index = 0; index < history.size(); index++) {
            if (history.get(index).version() == version) return index;
        }
        return -1;
    }

    private static int latestPendingOutlineIndex(List<OutlineVersion> history) {
        for (int index = history.size() - 1; index >= 0; index--) {
            if (history.get(index).status() == OutlineVersionStatus.ACCEPTED) return -1;
            if (history.get(index).status() == OutlineVersionStatus.PENDING_REVIEW) {
                return index;
            }
        }
        return -1;
    }

    private static OutlineVersion copyOutlineWithStatus(
            OutlineVersion item, OutlineVersionStatus status) {
        return new OutlineVersion(
                item.workId(), item.version(), item.content(), status,
                item.sourceMessageIndex());
    }
}
