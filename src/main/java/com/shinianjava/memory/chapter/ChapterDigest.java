package com.shinianjava.memory.chapter;
import com.shinianjava.writing.chapter.ChapterModels.*;
import java.util.*;
import java.security.MessageDigest;
import tools.jackson.databind.ObjectMapper;
/** Derived notes from one adopted version, never an execution permission or independent story truth. */
public record ChapterDigest(String workId,String chapterId,int version,Basis basis,String sourceHash,
        String protocol,String model,List<Item> items,com.shinianjava.memory.story.StoryDelta story) {
 public static final String LEGACY_PROTOCOL="chapter-digest-1";
 public static final String PROTOCOL="chapter-digest-2";
 public static final int MAX_BYTES=32768;
 public ChapterDigest(String workId,String chapterId,int version,Basis basis,String sourceHash,String protocol,String model,List<Item> items) {
  this(workId,chapterId,version,basis,sourceHash,protocol,model,items,null);
 }
 public enum Kind { EVENT,END_STATE,OPEN_THREAD }
 public enum Frame { NARRATED,CHARACTER_BELIEF,DREAM,UNCERTAIN }
 /** UTF-16 offsets into the unchanged source content, end exclusive. */
 public record Evidence(int start,int end,String quote) {
  public Evidence {if(start<0||end<=start||quote==null||quote.isBlank()||quote.length()>1000||end-start!=quote.length())throw new IllegalArgumentException("章节记忆定位无效");}
 }
 public record Item(Kind kind,Frame frame,String text,List<Evidence> evidence) {
  public Item {evidence=List.copyOf(evidence);if(kind==null||frame==null||text==null||text.isBlank()||text.length()>1000||evidence.isEmpty()||evidence.size()>3)throw new IllegalArgumentException("章节记忆条目无效");}
 }
 public ChapterDigest {
  items=List.copyOf(items);
  if(workId==null||workId.isBlank()||chapterId==null||chapterId.isBlank()||version<1||basis==null||sourceHash==null
    ||!sourceHash.matches("[0-9a-f]{64}")||!Set.of(PROTOCOL,LEGACY_PROTOCOL).contains(protocol)||model==null||model.isBlank()||model.length()>200||items.size()>12)
   throw new IllegalArgumentException("章节记忆元数据无效");
 }
 public boolean matches(Version source) {
  if(source==null||!workId.equals(source.workId())||!chapterId.equals(source.chapterId())||version!=source.version()
    ||!basis.equals(source.basis())||!sourceHash.equals(hash(source)))return false;
  for(var item:items)for(var e:item.evidence())if(e.end()>source.content().length()||!source.content().substring(e.start(),e.end()).equals(e.quote()))return false;
  return story==null||story.matches(source);
 }
 public static String hash(Version source){
  record Source(String work,String chapter,int version,String title,String content,Basis basis){}
  try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(new ObjectMapper().writeValueAsBytes(
   new Source(source.workId(),source.chapterId(),source.version(),source.title(),source.content(),source.basis()))));}
  catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
 }
}
