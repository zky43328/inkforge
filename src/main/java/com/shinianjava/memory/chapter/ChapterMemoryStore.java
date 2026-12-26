package com.shinianjava.memory.chapter;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import java.util.List;
public interface ChapterMemoryStore {
 List<ChapterMemoryTask> list(String work);
 void enqueue(Version source,int position);
 void invalidateFrom(String work,int position);
 void invalidateStructuredFrom(String work,int position);
 void applyCorrection(com.shinianjava.writing.chapter.ChapterModels.Version source,ChapterDigest digest);
 ChapterMemoryTask claim(String work,String chapter,int version,String operationId,boolean retry);
 void finish(ChapterMemoryTask claim,String state,ChapterDigest digest,String failureCode);
}
