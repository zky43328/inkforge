package com.shinianjava.memory.chapter.storage;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.application.persistence.MySqlOperationJournal;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
@Repository @Profile("mysql")
public class MySqlMemoryCorrectionStore implements MemoryCorrectionStore {
 private final MemoryCorrectionMapper mapper;private final MySqlOperationJournal journal;private final JsonMapper json=new JsonMapper();
 public MySqlMemoryCorrectionStore(MemoryCorrectionMapper mapper,MySqlOperationJournal journal){this.mapper=mapper;this.journal=journal;}
 public MemoryCorrection pending(String work,String conversation){return decode(mapper.pending(work,conversation));}
 public MemoryCorrection find(String work,String id){return decode(mapper.find(work,id));}
 public List<MemoryCorrection> list(String work,int offset,int limit){return mapper.list(work,offset,limit).stream().map(this::decode).toList();}
 private void writing(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("记忆纠正必须在作品短事务中提交");}
 public void insert(MemoryCorrection p){writing();mapper.insert(new MemoryCorrectionMapper.Row(p.workId(),p.id(),p.conversationId(),p.operationId(),p.chapterId(),p.version(),p.position(),p.sourceHash(),p.chapterRevision(),p.memoryHash(),p.sourceMessageIndex(),p.reviewMessageIndex(),p.authorNote(),p.reviewText(),encode(p.before(),p.beforeNote()),encode(p.after(),p.afterNote()),p.state(),p.decisionMessageIndex()));journal.effect();}
 public void decide(String work,String id,String state,int source){writing();if(!Set.of("APPLIED","REJECTED","STALE").contains(state)||mapper.decide(work,id,state,source)!=1)throw new IllegalStateException("纠正提案状态已改变");journal.effect();}
 public void invalidateFrom(String work,int position,String exceptId){writing();mapper.invalidateFrom(work,position,exceptId);journal.effect();}
 public void supersedeNote(MemoryCorrection proposal){writing();mapper.supersedeNote(proposal);journal.effect();}
 private record NoteSnapshot(String protocol,ChapterNote value){}
 private String encode(ChapterDigest digest,ChapterNote note){
  return json.writeValueAsString(note==null?digest:new NoteSnapshot(ChapterNote.PROTOCOL,note));
 }
 private MemoryCorrection decode(MemoryCorrectionMapper.Row r){
  if(r==null)return null;
  var before=json.readTree(r.beforeJson());var after=json.readTree(r.afterJson());
  boolean note=ChapterNote.PROTOCOL.equals(after.path("protocol").asText());
  return new MemoryCorrection(r.work(),r.id(),r.conversation(),r.operation(),r.chapter(),r.version(),r.position(),
   r.sourceHash(),r.revision(),r.memoryHash(),r.source(),r.review(),r.note(),r.reviewText(),
   note?null:json.treeToValue(before,ChapterDigest.class),note?null:json.treeToValue(after,ChapterDigest.class),
   r.state(),r.decision(),note?json.treeToValue(before.path("value"),ChapterNote.class):null,
   note?json.treeToValue(after.path("value"),ChapterNote.class):null);
 }
}
