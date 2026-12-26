package com.shinianjava.memory.chapter;
/** Persisted extraction state is separate from the chapter's adoption state. */
public record ChapterMemoryTask(String workId,String chapterId,int version,String protocol,int position,
        String sourceHash,String state,int attempts,String token,ChapterDigest digest,String failureCode) {}
