package com.shinianjava.memory.story;

import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.Version;

import java.util.Objects;

/** A character-knowledge change set extracted independently from one adopted chapter. */
public record ChapterKnowledge(String workId, String chapterId, int version, String sourceHash, StoryDelta delta) {
    public static final String PROTOCOL = "chapter-knowledge-1";

    public ChapterKnowledge {
        Objects.requireNonNull(delta);
        if (delta.facts().stream().anyMatch(fact -> fact.kind() != StoryDelta.Kind.KNOWLEDGE
                || fact.time() != StoryDelta.Time.CURRENT
                || (fact.frame() != StoryDelta.Frame.CHARACTER_BELIEF && fact.frame() != StoryDelta.Frame.UNCERTAIN))) {
            throw new IllegalArgumentException("独立结构化状态仅保存有知情者的当前认知");
        }
    }

    public boolean matches(Version source) {
        return source.workId().equals(workId) && source.chapterId().equals(chapterId) && source.version() == version
                && ChapterDigest.hash(source).equals(sourceHash) && delta.matches(source);
    }
}
