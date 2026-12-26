package com.shinianjava.writing.story;

import com.shinianjava.writing.snapshot.WritingSnapshotService;

import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.story.storage.StoryStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;

@Service
public class StoryService {
    private final StoryStore store;
    private final WritingSnapshotService snapshotService;
    private final Map<String, Story> stories = new HashMap<>();
    private final Map<String, List<StoryVersion>> versions = new HashMap<>();

    @Autowired
    public StoryService(WritingSnapshotService snapshotService) throws IOException {
        this.store = null;
        this.snapshotService = snapshotService;
    }

    public StoryService(StoryStore store) throws IOException {
        this.store = store;
        this.snapshotService = null;
        loadStories();
    }

    public synchronized Story create(String title, String content) throws IOException {
        if (snapshotService != null) return snapshotService.createStory(title, content);
        String id = UUID.randomUUID().toString();
        Story story = new Story(id, title, content);
        stories.put(id, story);
        List<StoryVersion> history = new ArrayList<>();
        history.add(new StoryVersion(1, title, content));
        versions.put(id, history);
        try {
            saveStories();
        } catch (IOException e) {
            stories.remove(id);
            versions.remove(id);
            throw e;
        }
        return story;
    }

    public synchronized Story getById(String id) {
        return snapshotService != null ? snapshotService.getStory(id) : stories.get(id);
    }

    private void saveStories() throws IOException {
        store.save(new StoryDate(stories, versions));
    }

    private void loadStories() throws IOException {
        StoryDate data = store.load();
        stories.putAll(data.stories());
        versions.putAll(data.versions());
    }

    public synchronized List<StoryVersion> getVersions(String id) {
        if (snapshotService != null) return snapshotService.getVersions(id);
        List<StoryVersion> history = versions.get(id);
        return history == null ? List.of() : List.copyOf(history);
    }

    public synchronized Story update(String id, String title, String content)
            throws IOException {
        if (snapshotService != null) return snapshotService.updateStory(id, title, content);
        Story current = stories.get(id);
        if (current == null) return null;
        List<StoryVersion> oldHistory = versions.get(id);
        List<StoryVersion> newHistory = oldHistory == null
                ? new ArrayList<>(List.of(new StoryVersion(
                        1, current.title(), current.content())))
                : new ArrayList<>(oldHistory);
        int nextVersion = newHistory.get(newHistory.size() - 1).version() + 1;
        Story updated = new Story(id, title, content);
        newHistory.add(new StoryVersion(nextVersion, title, content));
        stories.put(id, updated);
        versions.put(id, newHistory);
        try {
            saveStories();
        } catch (IOException e) {
            stories.put(id, current);
            if (oldHistory == null) versions.remove(id);
            else versions.put(id, oldHistory);
            throw e;
        }
        return updated;
    }

    public synchronized StoryVersion getVersion(String id, int version) {
        if (snapshotService != null) return snapshotService.getVersion(id, version);
        for (StoryVersion item : getVersions(id)) {
            if (item.version() == version) return item;
        }
        return null;
    }

    public synchronized Story restore(String id, int version) throws IOException {
        if (snapshotService != null) return snapshotService.restoreStory(id, version);
        StoryVersion selected = getVersion(id, version);
        return selected == null ? null : update(id, selected.title(), selected.content());
    }

    public synchronized List<Story> getStories() {
        return snapshotService != null
                ? snapshotService.getStories()
                : List.copyOf(stories.values());
    }

    public synchronized Story updateIfVersion(
            String id, int expectedVersion, String title, String content)
            throws IOException {
        if (snapshotService != null) {
            return snapshotService.updateIfVersion(id, expectedVersion, title, content);
        }
        if (stories.get(id) == null) return null;
        List<StoryVersion> history = versions.get(id);
        int currentVersion = history.get(history.size() - 1).version();
        if (currentVersion != expectedVersion) {
            throw new IllegalStateException("作品已更新，请基于最新版本重新生成候选");
        }
        return update(id, title, content);
    }
}
