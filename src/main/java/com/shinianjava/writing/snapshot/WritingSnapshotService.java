package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.candidate.CandidateReview;
import com.shinianjava.writing.candidate.CandidateStatus;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.storage.FileOutlineRepository;
import com.shinianjava.writing.outline.storage.OutlineRepository;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.story.StoryVersion;
import com.shinianjava.writing.candidate.StoryCandidate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class WritingSnapshotService {
    // 存哪由 Spring 按 profile 注入；文件模式下大纲（FileOutlineRepository）与正文/候选共享同一份 SnapshotState。
    private final OutlineRepository repository;
    private final SnapshotState state;

    @Autowired
    public WritingSnapshotService(OutlineRepository repository, SnapshotState state) {
        this.repository = repository;
        this.state = state;
    }

    /** 测试/旧调用的构造：基于给定 store 建共享快照内核 + 文件实现，行为与旧版一致。 */
    public WritingSnapshotService(WritingSnapshotStore store) throws IOException {
        this(new SnapshotState(store));
    }

    private WritingSnapshotService(SnapshotState state) {
        this.state = state;
        this.repository = new FileOutlineRepository(state);
    }

    public WritingSnapshot current() { return state.current(); }

    public void publish(WritingSnapshot next) throws IOException { state.publish(next); }

    /** 与内部快照写入共享同一把锁，供需要在锁内做多步只读核对的调用方使用。 */
    public Object snapshotLock() { return state; }

    // ---------------- Story ----------------

    public Story createStory(String title, String content) throws IOException {
        synchronized (state) {
            String id = UUID.randomUUID().toString();
            Story story = new Story(id, title, content);
            WritingSnapshot cur = state.current();
            Map<String, Story> stories = copyStories(cur.storyDate());
            Map<String, List<StoryVersion>> versions = copyVersions(cur.storyDate());
            stories.put(id, story);
            versions.put(id, new ArrayList<>(List.of(new StoryVersion(1, title, content))));
            publish(new WritingSnapshot(new StoryDate(stories, versions), cur.candidates(),
                    cur.outlines(), cur.platformSelections()));
            return story;
        }
    }

    public Story getStory(String id) {
        synchronized (state) { return state.current().storyDate().stories().get(id); }
    }

    public List<Story> getStories() {
        synchronized (state) { return List.copyOf(state.current().storyDate().stories().values()); }
    }

    public List<StoryVersion> getVersions(String id) {
        synchronized (state) {
            List<StoryVersion> history = state.current().storyDate().versions().get(id);
            return history == null ? List.of() : List.copyOf(history);
        }
    }

    public StoryVersion getVersion(String id, int version) {
        for (StoryVersion item : getVersions(id)) {
            if (item.version() == version) return item;
        }
        return null;
    }

    public Story updateStory(String id, String title, String content) throws IOException {
        synchronized (state) {
            WritingSnapshot cur = state.current();
            Story oldStory = cur.storyDate().stories().get(id);
            if (oldStory == null) return null;
            List<StoryVersion> oldHistory = cur.storyDate().versions().get(id);
            List<StoryVersion> newHistory = oldHistory == null
                    ? new ArrayList<>(List.of(new StoryVersion(1, oldStory.title(), oldStory.content())))
                    : new ArrayList<>(oldHistory);
            int nextVersion = newHistory.get(newHistory.size() - 1).version() + 1;
            Story updated = new Story(id, title, content);
            newHistory.add(new StoryVersion(nextVersion, title, content));
            Map<String, Story> stories = copyStories(cur.storyDate());
            Map<String, List<StoryVersion>> versions = copyVersions(cur.storyDate());
            stories.put(id, updated);
            versions.put(id, newHistory);
            publish(new WritingSnapshot(new StoryDate(stories, versions), cur.candidates(),
                    cur.outlines(), cur.platformSelections()));
            return updated;
        }
    }

    public Story updateIfVersion(String id, int expectedVersion, String title, String content) throws IOException {
        synchronized (state) {
            WritingSnapshot cur = state.current();
            Story story = cur.storyDate().stories().get(id);
            if (story == null) return null;
            List<StoryVersion> history = getVersions(id);
            if (history.isEmpty()) throw new IllegalStateException("作品版本历史不存在");
            int currentVersion = history.get(history.size() - 1).version();
            if (currentVersion != expectedVersion) {
                throw new IllegalStateException("作品已更新，请基于最新版本重新生成候选");
            }
            return updateStory(id, title, content);
        }
    }

    public Story restoreStory(String id, int version) throws IOException {
        synchronized (state) {
            StoryVersion selected = getVersion(id, version);
            return selected == null ? null : updateStory(id, selected.title(), selected.content());
        }
    }

    public StoryCandidate createCandidate(String storyId, String title, String content) throws IOException {
        synchronized (state) {
            WritingSnapshot cur = state.current();
            if (cur.storyDate().stories().get(storyId) == null) return null;
            List<StoryVersion> history = getVersions(storyId);
            if (history.isEmpty()) throw new IllegalStateException("作品版本历史不存在");
            int baseVersion = history.get(history.size() - 1).version();
            StoryCandidate candidate = new StoryCandidate(
                    UUID.randomUUID().toString(), storyId, baseVersion, title, content, CandidateStatus.PENDING);
            Map<String, StoryCandidate> candidates = new HashMap<>(cur.candidates());
            candidates.put(candidate.id(), candidate);
            publish(new WritingSnapshot(cur.storyDate(), candidates, cur.outlines(), cur.platformSelections()));
            return candidate;
        }
    }

    public StoryCandidate getCandidate(String id) {
        synchronized (state) { return state.current().candidates().get(id); }
    }

    public StoryCandidate rejectCandidate(String id) throws IOException {
        synchronized (state) {
            StoryCandidate candidate = state.current().candidates().get(id);
            if (candidate == null) return null;
            if (candidate.status() != CandidateStatus.PENDING) {
                throw new IllegalStateException("只有待审阅候选可以拒绝");
            }
            StoryCandidate rejected = new StoryCandidate(
                    candidate.id(), candidate.storyId(), candidate.baseVersion(),
                    candidate.title(), candidate.content(), CandidateStatus.REJECTED);
            Map<String, StoryCandidate> candidates = new HashMap<>(state.current().candidates());
            candidates.put(id, rejected);
            WritingSnapshot cur = state.current();
            publish(new WritingSnapshot(cur.storyDate(), candidates, cur.outlines(), cur.platformSelections()));
            return rejected;
        }
    }

    public WritingSnapshot acceptCandidate(String candidateId) throws IOException {
        synchronized (state) {
            WritingSnapshot cur = state.current();
            StoryCandidate candidate = cur.candidates().get(candidateId);
            if (candidate == null) throw new IllegalArgumentException("候选不存在");
            if (candidate.status() != CandidateStatus.PENDING) {
                throw new IllegalStateException("只有待审阅候选可以接受");
            }
            Story story = cur.storyDate().stories().get(candidate.storyId());
            List<StoryVersion> oldHistory = cur.storyDate().versions().get(candidate.storyId());
            if (story == null || oldHistory == null || oldHistory.isEmpty()) {
                throw new IllegalStateException("候选对应的作品或历史不存在");
            }
            StoryVersion latest = oldHistory.get(oldHistory.size() - 1);
            if (latest.version() != candidate.baseVersion()) {
                throw new IllegalStateException("候选已经过期");
            }
            Map<String, Story> stories = copyStories(cur.storyDate());
            Map<String, List<StoryVersion>> versions = copyVersions(cur.storyDate());
            Map<String, StoryCandidate> candidates = new HashMap<>(cur.candidates());
            stories.put(story.id(), new Story(story.id(), candidate.title(), candidate.content()));
            List<StoryVersion> nextHistory = new ArrayList<>(oldHistory);
            nextHistory.add(new StoryVersion(latest.version() + 1, candidate.title(), candidate.content()));
            versions.put(story.id(), nextHistory);
            StoryCandidate accepted = new StoryCandidate(
                    candidate.id(), candidate.storyId(), candidate.baseVersion(),
                    candidate.title(), candidate.content(), CandidateStatus.ACCEPTED);
            candidates.put(candidateId, accepted);
            publish(new WritingSnapshot(new StoryDate(stories, versions), candidates,
                    cur.outlines(), cur.platformSelections()));
            return state.current();
        }
    }

    public StoryCandidate acceptCandidateResult(String candidateId) throws IOException {
        WritingSnapshot snapshot = acceptCandidate(candidateId);
        return snapshot.candidates().get(candidateId);
    }

    public CandidateReview getReview(String id) {
        synchronized (state) {
            WritingSnapshot cur = state.current();
            StoryCandidate candidate = cur.candidates().get(id);
            if (candidate == null) return null;
            List<StoryVersion> history = getVersions(candidate.storyId());
            StoryVersion base = null;
            for (StoryVersion version : history) {
                if (version.version() == candidate.baseVersion()) { base = version; break; }
            }
            if (base == null) throw new IllegalStateException("候选对应的基稿不存在");
            StoryVersion currentStory = history.get(history.size() - 1);
            boolean outdated = candidate.status() == CandidateStatus.PENDING
                    && currentStory.version() != candidate.baseVersion();
            return new CandidateReview(candidate, base, currentStory, outdated);
        }
    }

    public StoryCandidate createMergedCandidate(String candidateId, int expectedVersion, String title, String content)
            throws IOException {
        synchronized (state) {
            WritingSnapshot cur = state.current();
            StoryCandidate original = cur.candidates().get(candidateId);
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
                    UUID.randomUUID().toString(), original.storyId(), expectedVersion, title, content, CandidateStatus.PENDING);
            Map<String, StoryCandidate> candidates = new HashMap<>(cur.candidates());
            candidates.put(merged.id(), merged);
            publish(new WritingSnapshot(cur.storyDate(), candidates, cur.outlines(), cur.platformSelections()));
            return merged;
        }
    }

    // ---------------- Outline / Platform (委托仓储) ----------------

    public List<OutlineVersion> getOutlineHistory(String workId) { return repository.history(workId); }

    public void requireOutlineHistoryUnchanged(String workId, List<OutlineVersion> expectedHistory) {
        repository.requireUnchanged(workId, expectedHistory);
    }

    public <T> T commitIfOutlineHistoryUnchanged(
            String workId, List<OutlineVersion> expectedHistory, Supplier<T> commit) {
        // 与旧实现保持同一“写作快照锁”契约：提交回调（如追加助手消息）在本实例监视器内执行。
        synchronized (this) {
            return repository.guard(workId, expectedHistory, commit);
        }
    }

    public OutlineVersion acceptOutlineIfUnchanged(
            String workId, List<OutlineVersion> expectedHistory, int version) throws IOException {
        return repository.acceptIfUnchanged(workId, expectedHistory, version);
    }

    public OutlineVersion createPendingOutlineIfUnchanged(
            String workId, List<OutlineVersion> expectedHistory, String content, int sourceMessageIndex)
            throws IOException {
        return repository.createIfUnchanged(workId, expectedHistory, content, sourceMessageIndex);
    }

    public OutlineVersion getCurrentAcceptedOutline(String workId) { return repository.accepted(workId); }

    public OutlineVersion getLatestPendingOutline(String workId) { return repository.pending(workId); }

    public OutlineVersion createPendingOutline(String workId, String content, int sourceMessageIndex) throws IOException {
        return repository.create(workId, content, sourceMessageIndex);
    }

    public OutlineVersion acceptOutline(String workId, int version) throws IOException {
        return repository.accept(workId, version);
    }

    public List<PlatformSelection> getPlatformSelections(String workId) { return repository.selections(workId); }

    public PlatformSelection getCurrentPlatformSelection(String workId) { return repository.selection(workId); }

    public PlatformSelection selectPlatformIfUnchanged(String workId,
            List<OutlineVersion> expectedOutlineHistory, long expectedRevision, PlatformSelection proposed)
            throws IOException {
        return repository.selectIfUnchanged(workId, expectedOutlineHistory, expectedRevision, proposed);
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
}
