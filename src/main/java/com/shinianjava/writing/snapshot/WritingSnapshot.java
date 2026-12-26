package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.candidate.StoryCandidate;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.story.StoryVersion;
import com.shinianjava.writing.platform.PlatformSelection;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public record WritingSnapshot(StoryDate storyDate, //正文和版本历史
                              Map<String, StoryCandidate> candidates, // 候选及其状态
                              Map<String, List<OutlineVersion>> outlines, // 作品大纲历史
                              Map<String, List<PlatformSelection>> platformSelections
) {
    public WritingSnapshot(StoryDate storyDate,
                           Map<String, StoryCandidate> candidates) {
        this(storyDate, candidates, Map.of(), Map.of());
    }

    public WritingSnapshot(StoryDate storyDate, Map<String, StoryCandidate> candidates,
                           Map<String, List<OutlineVersion>> outlines) {
        this(storyDate, candidates, outlines, Map.of());
    }

    public WritingSnapshot {
        Map<String, List<StoryVersion>> copiedVersions = new HashMap<>();

        for (var entry : storyDate.versions().entrySet()) {
            copiedVersions.put(
                    entry.getKey(),
                    List.copyOf(entry.getValue())
            );
        }

        storyDate = new StoryDate(
                Map.copyOf(storyDate.stories()),
                Map.copyOf(copiedVersions)
        );

        candidates = candidates == null ? Map.of() : Map.copyOf(candidates);

        Map<String, List<OutlineVersion>> copiedOutlines = new HashMap<>();
        if (outlines != null) {
            for (var entry : outlines.entrySet()) {
                copiedOutlines.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
        }
        outlines = Map.copyOf(copiedOutlines);
        Map<String, List<PlatformSelection>> copiedSelections = new HashMap<>();
        if (platformSelections != null) {
            for (var entry : platformSelections.entrySet()) {
                var history = List.copyOf(entry.getValue());
                for (int index = 0; index < history.size(); index++) {
                    PlatformSelection selection = history.get(index);
                    if (!entry.getKey().equals(selection.workId()) || selection.revision() != index + 1L)
                        throw new IllegalArgumentException("平台历史归属或修订号不一致");
                }
                copiedSelections.put(entry.getKey(), history);
            }
        }
        platformSelections = Map.copyOf(copiedSelections);
    }
}
