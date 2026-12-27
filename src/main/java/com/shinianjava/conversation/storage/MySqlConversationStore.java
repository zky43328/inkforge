package com.shinianjava.conversation.storage;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.MySqlOperationJournal;
import com.shinianjava.application.persistence.MySqlCommitBoundary;
import com.shinianjava.conversation.model.*;
import com.shinianjava.writing.work.storage.WorkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.function.Supplier;
@Service @Profile("mysql")
public class MySqlConversationStore implements ConversationRepository {
    private final ConversationMapper mapper;
    private final WorkMapper works;
    private final MySqlCommitBoundary boundary;
    @Autowired
    private MySqlOperationJournal journal;
    public MySqlConversationStore(ConversationMapper mapper,WorkMapper works,MySqlCommitBoundary boundary){this.mapper=mapper;this.works=works;this.boundary=boundary;}
    public Conversation find(String work,String conversation){
        if(works.get(work)==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        var value=mapper.find(work,conversation);
        if(value==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"会话不存在或不属于当前作品");
        return value;
    }
    public List<Conversation> list(String work){return boundary.inWork(work,()->mapper.list(work));}
    public Conversation create(String work){return boundary.inWork(work,()->{String id=UUID.randomUUID().toString();mapper.insert(work,id);return new Conversation(id,work);});}
    public List<ChatMessage> messages(String work,String conversation){find(work,conversation);return List.copyOf(mapper.messages(work,conversation));}
    public ChatMessage append(String work,String conversation,Integer expected,String role,String content){
        if(content==null||content.isBlank())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"消息内容不能为空");
        return boundary.inWork(work,()->{
            Integer count=mapper.lockCount(work,conversation);
            if(count==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"会话不存在");
            if(expected!=null && !count.equals(expected))throw new ResponseStatusException(HttpStatus.CONFLICT,"会话已更新，请重新查看");
            mapper.append(work,conversation,count,role,content);mapper.increaseCount(work,conversation);works.touch(work);journal.effect();
            return new ChatMessage(role,content);
        });
    }
    public <T>T guard(String work,String conversation,List<ChatMessage> expected,Integer source,Supplier<T> commit){
        return boundary.inWork(work,()->{
            var count=mapper.lockCount(work,conversation);
            if(count==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"会话不存在");
            var actual=mapper.messages(work,conversation);
            if(!actual.equals(expected))throw new ResponseStatusException(HttpStatus.CONFLICT,"会话依据已变化");
            if(source!=null && (source<0||source>=actual.size()||!"user".equals(actual.get(source).role())))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"来源必须是当前会话作者消息");
            return com.shinianjava.application.persistence.DatabaseSourceScope.with(work,conversation,commit);
        });
    }
    @Override public void delete(String work,String conversation){ find(work,conversation); mapper.softDelete(work,conversation); }
    @Override public ChatMessage addUserMessage(String work,String conversation,String content){return append(work,conversation,null,"user",content);}
    @Override public ChatMessage addAssistantMessage(String work,String conversation,int expectedMessageCount,String content){return append(work,conversation,expectedMessageCount,"assistant",content);}
    @Override public <T>T guardMessages(String work,String conversation,List<ChatMessage> expected,Integer source,Supplier<T> commit){return guard(work,conversation,expected,source,commit);}
}
