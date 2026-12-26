package com.shinianjava.memory.conversation.storage;
import com.shinianjava.memory.conversation.*;
import org.springframework.stereotype.Repository;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
@Repository @Profile("mysql")
public class MySqlConversationDigestStore implements ConversationDigestStore {
 private final ConversationDigestMapper mapper;
 private final ObjectMapper json=new ObjectMapper();
 public MySqlConversationDigestStore(ConversationDigestMapper mapper){this.mapper=mapper;}
 public List<ConversationDigest> list(String work,String conversation){
  return mapper.list(work,conversation).stream().map(r->new ConversationDigest(r.work(),r.conversation(),r.from(),r.through(),r.hash(),r.protocol(),r.model(),
   List.of(json.readValue(r.items(),ConversationDigest.Item[].class)))).toList();
 }
 public ConversationDigest append(ConversationDigest d){
  if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("摘要保存必须在会话来源短事务中执行");
  var scope=com.shinianjava.application.persistence.DatabaseSourceScope.current();
  if(scope==null||!scope.work().equals(d.workId())||!scope.conversation().equals(d.conversationId()))
    throw new IllegalStateException("摘要保存必须绑定当前会话来源");
  var saved=list(d.workId(),d.conversationId()).stream().filter(s->s.fromIndex()==d.fromIndex()&&s.throughIndex()==d.throughIndex()&&s.promptVersion().equals(d.promptVersion())).findFirst();
  if(saved.isPresent()){
   if(!saved.get().sourceHash().equals(d.sourceHash()))throw new IllegalStateException("摘要来源已变化");
   return saved.get();
  }
  mapper.insert(new ConversationDigestMapper.Row(d.workId(),d.conversationId(),d.fromIndex(),d.throughIndex(),d.sourceHash(),d.promptVersion(),d.model(),json.writeValueAsString(d.items())));
  return d;
 }
}
