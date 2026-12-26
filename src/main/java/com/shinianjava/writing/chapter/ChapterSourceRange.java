package com.shinianjava.writing.chapter;

import com.shinianjava.writing.chapter.ChapterModels.Document;
import com.shinianjava.writing.chapter.ChapterModels.Version;

/** Shared UTF-16 range rules for reading frozen chapter versions. */
public record ChapterSourceRange(int start, int end, String content) {
    public static final int MAX_LENGTH = 2000;

    public static boolean adopted(Document chapter, Version version) {
        return chapter != null && version != null && chapter.id().equals(version.chapterId())
                && chapter.workId().equals(version.workId())
                && Integer.valueOf(version.version()).equals(chapter.acceptedVersion());
    }

    public static ChapterSourceRange read(Version version, int start, int length) {
        int end = endOf(version, start, length);
        return new ChapterSourceRange(start, end, version.content().substring(start, end));
    }

    public static int endOf(Version version, int start, int length) {
        String raw = version.content();
        if (start < 0 || start > raw.length() || length < 1 || length > MAX_LENGTH || splitsPair(raw, start))
            throw new IllegalArgumentException("章节原文范围无效");
        int end = (int) Math.min(raw.length(), (long) start + length);
        if (splitsPair(raw, end)) end--;
        if (end == start && start < raw.length()) throw new IllegalArgumentException("章节原文范围无效");
        return end;
    }

    private static boolean splitsPair(String raw, int index) {
        return index > 0 && index < raw.length()
                && Character.isHighSurrogate(raw.charAt(index - 1)) && Character.isLowSurrogate(raw.charAt(index));
    }
}
