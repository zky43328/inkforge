package com.shinianjava.writing.candidate;

import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.story.StoryService;

import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.story.StoryVersion;
import com.shinianjava.writing.candidate.storage.CandidateStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CandidateService {
    private final StoryService storyService;
    private final CandidateStore candidateStore;
    private final WritingSnapshotService snapshotService;
    private final Map<String, StoryCandidate> candidates = new HashMap<>();

    @Autowired
    public CandidateService(WritingSnapshotService snapshotService) {
        this.storyService = null;
        this.candidateStore = null;
        this.snapshotService = snapshotService;
    }

    public CandidateService(StoryService storyService, CandidateStore candidateStore)
            throws IOException {
        this.storyService = storyService;
        this.candidateStore = candidateStore;
        this.snapshotService = null;
        candidates.putAll(candidateStore.load());
    }

    public synchronized StoryCandidate create(String storyId, String title, String content)
            throws IOException {
        if (snapshotService != null) {
            return snapshotService.createCandidate(storyId, title, content);
        }
        if (storyService.getById(storyId) == null) return null;
        List<StoryVersion> history = storyService.getVersions(storyId);
        int baseVersion = history.get(history.size() - 1).version();
        StoryCandidate candidate = new StoryCandidate(
                UUID.randomUUID().toString(), storyId, baseVersion, title, content,
                CandidateStatus.PENDING);
        candidates.put(candidate.id(), candidate);
        try {
            candidateStore.save(candidates);
        } catch (IOException e) {
            candidates.remove(candidate.id());
            throw e;
        }
        return candidate;
    }

    public synchronized StoryCandidate getById(String id) {
        return snapshotService != null ? snapshotService.getCandidate(id) : candidates.get(id);
    }

    public synchronized StoryCandidate reject(String id) throws IOException {
        if (snapshotService != null) return snapshotService.rejectCandidate(id);
        StoryCandidate candidate = candidates.get(id);
        if (candidate == null) return null;
        if (candidate.status() != CandidateStatus.PENDING) {
            throw new IllegalStateException("只有待审阅候选可以拒绝");
        }
        StoryCandidate rejected = new StoryCandidate(
                candidate.id(), candidate.storyId(), candidate.baseVersion(),
                candidate.title(), candidate.content(), CandidateStatus.REJECTED);
        candidates.put(id, rejected);
        try {
            candidateStore.save(candidates);
        } catch (IOException e) {
            candidates.put(id, candidate);
            throw e;
        }
        return rejected;
    }

    public synchronized StoryCandidate accept(String id) throws IOException {
        if (snapshotService != null) return snapshotService.acceptCandidateResult(id);
        StoryCandidate candidate = candidates.get(id);
        if (candidate == null) return null;
        if (candidate.status() != CandidateStatus.PENDING) {
            throw new IllegalStateException("只有待审阅候选可以接受");
        }
        Story updated = storyService.updateIfVersion(
                candidate.storyId(), candidate.baseVersion(),
                candidate.title(), candidate.content());
        if (updated == null) throw new IllegalStateException("候选对应的作品不存在");

        StoryCandidate accepted = new StoryCandidate(
                candidate.id(), candidate.storyId(), candidate.baseVersion(),
                candidate.title(), candidate.content(), CandidateStatus.ACCEPTED);
        candidates.put(id, accepted);
        try {
            candidateStore.save(candidates);
        } catch (IOException e) {
            candidates.put(id, candidate);
            throw e;
        }
        return accepted;
    }

    public synchronized CandidateReview getReview(String id) {
        if (snapshotService != null) return snapshotService.getReview(id);
        StoryCandidate candidate = candidates.get(id);
        if (candidate == null) return null;
        List<StoryVersion> history = storyService.getVersions(candidate.storyId());
        StoryVersion base = null;
        for (StoryVersion version : history) {
            if (version.version() == candidate.baseVersion()) {
                base = version;
                break;
            }
        }
        if (base == null) throw new IllegalStateException("候选对应的基稿不存在");
        StoryVersion current = history.get(history.size() - 1);
        boolean outdated = candidate.status() == CandidateStatus.PENDING
                && current.version() != candidate.baseVersion();
        return new CandidateReview(candidate, base, current, outdated);
    }

    public synchronized StoryCandidate createMergedCandidate(
            String candidateId, int expectedVersion, String title, String content)
            throws IOException {
        if (snapshotService != null) {
            return snapshotService.createMergedCandidate(
                    candidateId, expectedVersion, title, content);
        }
        StoryCandidate original = candidates.get(candidateId);
        if (original == null) return null;
        if (original.status() != CandidateStatus.PENDING) {
            throw new IllegalStateException("只有待审阅候选可以继续合并");
        }
        List<StoryVersion> history = storyService.getVersions(original.storyId());
        if (history.isEmpty()) throw new IllegalStateException("作品版本历史不存在");
        StoryVersion current = history.get(history.size() - 1);
        if (current.version() != expectedVersion) {
            throw new IllegalStateException("作品已更新，请重新查看当前稿后再合并");
        }
        StoryCandidate merged = new StoryCandidate(
                UUID.randomUUID().toString(), original.storyId(), expectedVersion,
                title, content, CandidateStatus.PENDING);
        candidates.put(merged.id(), merged);
        try {
            candidateStore.save(candidates);
        } catch (IOException e) {
            candidates.remove(merged.id());
            throw e;
        }
        return merged;
    }
}
