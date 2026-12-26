package com.shinianjava.memory.chapter.storage;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import org.springframework.stereotype.Repository;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
@Repository @Profile("mysql")
public class MySqlChapterMemoryStore implements ChapterMemoryStore {
 private final ChapterMemoryMapper mapper;
 private final ObjectMapper json=new ObjectMapper();
 public MySqlChapterMemoryStore(ChapterMemoryMapper mapper){this.mapper=mapper;}
 public List<ChapterMemoryTask> list(String work){return mapper.list(work).stream().filter(row -> ChapterDigest.PROTOCOL.equals(row.protocol())||ChapterDigest.LEGACY_PROTOCOL.equals(row.protocol())).map(this::decode).toList();}
 private void requireTransaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("章节记忆写入必须在作品短事务中执行");}
 public void enqueue(Version source,int position){
  requireTransaction();var existing=list(source.workId()).stream().filter(t->t.chapterId().equals(source.chapterId())&&t.version()==source.version()&&t.protocol().equals(ChapterDigest.PROTOCOL)).findFirst();
  if(existing.isPresent()){if(!existing.get().sourceHash().equals(ChapterDigest.hash(source)))throw new IllegalStateException("章节记忆来源不一致");return;}
  mapper.enqueue(new ChapterMemoryMapper.Row(source.workId(),source.chapterId(),source.version(),ChapterDigest.PROTOCOL,position,ChapterDigest.hash(source),"PENDING",0,null,null,null));
 }
 public void invalidateFrom(String work,int position){invalidate(work,position,false);}
 public void invalidateStructuredFrom(String work,int position){invalidate(work,position,true);}
 private void invalidate(String work,int position,boolean structuredOnly){
  requireTransaction();mapper.invalidateAttempts(work,position,structuredOnly);mapper.invalidateTasks(work,position,structuredOnly);}
 public void applyCorrection(Version source,ChapterDigest digest){
  requireTransaction();if(digest==null||digest.story()==null||!ChapterDigest.PROTOCOL.equals(digest.protocol())||!digest.matches(source))throw new IllegalArgumentException("纠正结果来源不符");
  var task=list(source.workId()).stream().filter(t->t.chapterId().equals(source.chapterId())&&t.version()==source.version()&&t.protocol().equals(ChapterDigest.PROTOCOL)).findFirst().orElseThrow();
  if(mapper.correct(encode(task),json.writeValueAsString(digest))!=1)throw new IllegalStateException("纠正来源状态已改变");
 }
 public ChapterMemoryTask claim(String work,String chapter,int version,String operation,boolean retry){
  requireTransaction();var task=list(work).stream().filter(t->t.chapterId().equals(chapter)&&t.version()==version&&t.protocol().equals(ChapterDigest.PROTOCOL)).findFirst().orElse(null);
  if(task==null)return null;var row=encode(task);if(mapper.hasOperation(row,operation)>0)return null;
  String token=UUID.randomUUID().toString();if(mapper.claim(row,token,retry)!=1)return null;mapper.attempt(row,operation,token);
  return list(work).stream().filter(t->t.chapterId().equals(chapter)&&t.version()==version&&t.protocol().equals(ChapterDigest.PROTOCOL)).findFirst().orElseThrow();
 }
 public void finish(ChapterMemoryTask task,String state,ChapterDigest digest,String failure){
  requireTransaction();if(!Set.of("SUCCEEDED","FAILED","STALE").contains(state))throw new IllegalArgumentException("任务完成状态无效");
  if("SUCCEEDED".equals(state)&&(digest==null||!digest.workId().equals(task.workId())||!digest.chapterId().equals(task.chapterId())
     ||!digest.protocol().equals(task.protocol())||digest.version()!=task.version()||!digest.sourceHash().equals(task.sourceHash())))throw new IllegalArgumentException("任务结果来源错误");
  var row=encode(task);int changed=mapper.finish(row,state,digest==null?null:json.writeValueAsString(digest),failure);
  mapper.finishAttempt(row,changed==1?state:"STALE",changed==1?failure:"SOURCE_CHANGED");
 }
 private ChapterMemoryTask decode(ChapterMemoryMapper.Row r){return new ChapterMemoryTask(r.work(),r.chapter(),r.version(),r.protocol(),r.position(),r.hash(),r.state(),r.attempts(),r.token(),r.digest()==null?null:json.readValue(r.digest(),ChapterDigest.class),r.failure());}
 private ChapterMemoryMapper.Row encode(ChapterMemoryTask t){return new ChapterMemoryMapper.Row(t.workId(),t.chapterId(),t.version(),t.protocol(),t.position(),t.sourceHash(),t.state(),t.attempts(),t.token(),null,t.failureCode());}
}
