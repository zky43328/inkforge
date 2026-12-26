package com.shinianjava.memory.chapter;
import com.shinianjava.writing.chapter.ChapterModels.Ref;
import java.util.List;
/** A read-time projection; only current adopted sources may expose a usable digest. */
public record ChapterDigestView(String workId,long chapterRevision,List<Entry> chapters) {
 public ChapterDigestView {chapters=List.copyOf(chapters);}
 public record Entry(Ref source,int position,String state,int attempts,String failureCode,ChapterDigest digest,ChapterDigest legacyDigest){
  public Entry(Ref source,int position,String state,int attempts,String failureCode,ChapterDigest digest){this(source,position,state,attempts,failureCode,digest,null);}
 }
 /** A valid legacy narrative digest may serve continuation, but has no structured story projection. */
 public ChapterDigest find(String chapter,int version){
  for(var e:chapters)if(e.source().chapterId().equals(chapter)&&e.source().version()==version){
   if("SUCCEEDED".equals(e.state())&&e.digest()!=null)return e.digest();
   return e.legacyDigest();
  }return null;
 }
}
