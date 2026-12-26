package com.shinianjava.memory.chapter;
import java.util.HexFormat;
import java.security.MessageDigest;
import tools.jackson.databind.json.JsonMapper;
/** Immutable before/after audit. APPLIED records may be historical; effective state must be checked against current source. */
public record MemoryCorrection(String workId,String id,String conversationId,String operationId,String chapterId,int version,
 int position,String sourceHash,long chapterRevision,String memoryHash,int sourceMessageIndex,int reviewMessageIndex,
 String authorNote,String reviewText,ChapterDigest before,ChapterDigest after,String state,Integer decisionMessageIndex,
 ChapterNote beforeNote,ChapterNote afterNote) {
 public MemoryCorrection(String workId,String id,String conversationId,String operationId,String chapterId,int version,
  int position,String sourceHash,long chapterRevision,String memoryHash,int sourceMessageIndex,int reviewMessageIndex,
  String authorNote,String reviewText,ChapterDigest before,ChapterDigest after,String state,Integer decisionMessageIndex) {
  this(workId,id,conversationId,operationId,chapterId,version,position,sourceHash,chapterRevision,memoryHash,
   sourceMessageIndex,reviewMessageIndex,authorNote,reviewText,before,after,state,decisionMessageIndex,null,null);
 }
 public boolean chapterNote(){return afterNote!=null;}
 public static String hash(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(new JsonMapper().writeValueAsBytes(value)));}
 catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
 public MemoryCorrection withState(String state,Integer decision){return new MemoryCorrection(workId,id,conversationId,operationId,chapterId,version,position,sourceHash,chapterRevision,memoryHash,sourceMessageIndex,reviewMessageIndex,authorNote,reviewText,before,after,state,decision,beforeNote,afterNote);}
}
