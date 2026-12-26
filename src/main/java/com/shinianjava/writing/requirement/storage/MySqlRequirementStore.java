package com.shinianjava.writing.requirement.storage;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.MySqlOperationJournal;
import com.shinianjava.application.persistence.MySqlCommitBoundary;
import com.shinianjava.application.requirement.change.RequirementChange;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.storage.MySqlConversationStore;
import com.shinianjava.writing.requirement.*;
import com.shinianjava.memory.DecisionTimeline;
import com.shinianjava.writing.work.storage.WorkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.function.Supplier;
@Service @Profile("mysql")
public class MySqlRequirementStore implements RequirementRepository {
    private final RequirementMapper mapper;
    private final MySqlCommitBoundary boundary;
    @Autowired
    private MySqlOperationJournal journal;
    private final MySqlConversationStore chats;
    private final WorkMapper works;
    public MySqlRequirementStore(RequirementMapper mapper,MySqlCommitBoundary boundary,MySqlConversationStore chats,WorkMapper works){this.mapper=mapper;this.boundary=boundary;this.chats=chats;this.works=works;}
    public WorkRequirementSnapshot snapshot(String work){return boundary.inWork(work,()->{long version=mapper.version(work);return new WorkRequirementSnapshot(work,version,List.copyOf(mapper.items(work,version)));});}
    public List<DecisionTimeline.Change> history(String work, String key, long throughVersion, int limit) {
        return boundary.inWork(work, () -> mapper.history(work, key, throughVersion, limit).stream()
                .map(RequirementMapper.HistoryRow::change).toList());
    }
    public WorkRequirement confirm(String work,String key,String value,String conversation,int source){
        if(key==null||key.isBlank()||key.length()>128||value==null||value.isBlank())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"要求名称和内容不能为空且名称最多128字符");
        return boundary.inWork(work,()->{
            validateSource(work,conversation,source);
            long version=mapper.version(work);
            var items=new TreeMap<String,WorkRequirement>();
            mapper.items(work,version).forEach(item->items.put(item.key(),item));
            var changed=new WorkRequirement(work,key,value,conversation,source);items.put(key,changed);
            save(work,version+1,items.values());return changed;
        });
    }
    public WorkRequirementSnapshot replacements(String work,long expected,List<RequirementChange> changes,String conversation,int source){
        return guard(work,expected,()->{
            validateSource(work,conversation,source);
            if(changes==null||changes.isEmpty()||changes.size()>8)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"需要1至8项替换");
            var items=new TreeMap<String,WorkRequirement>();mapper.items(work,expected).forEach(item->items.put(item.key(),item));
            var keys=new HashSet<String>();
            for(var change:changes){
                if(change==null||change.key()==null||!keys.add(change.key())||!items.containsKey(change.key())||!items.get(change.key()).value().equals(change.oldValue())||change.newValue()==null||change.newValue().isBlank()||change.newValue().equals(change.oldValue()))throw new ResponseStatusException(HttpStatus.CONFLICT,"要求替换依据无效");
                items.put(change.key(),new WorkRequirement(work,change.key(),change.newValue(),conversation,source));
            }
            save(work,expected+1,items.values());return new WorkRequirementSnapshot(work,expected+1,List.copyOf(items.values()));
        });
    }
    public <T>T guard(String work,long expected,Supplier<T> commit){return boundary.inWork(work,()->{
        if(mapper.version(work)!=expected)throw new ResponseStatusException(HttpStatus.CONFLICT,"创作要求已变化");
        return commit.get();
    });}
    private void validateSource(String work,String conversation,int source){var messages=chats.messages(work,conversation);if(source<0||source>=messages.size()||!"user".equals(messages.get(source).role()))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"要求来源必须是作者消息");}
    private void save(String work,long version,Collection<WorkRequirement> items){mapper.snapshot(work,version);for(var item:items)mapper.item(version,item);mapper.moveHead(work,version);works.touch(work);journal.effect();}

    @Override public List<DecisionTimeline.Change> decisionHistory(String work,String key,long throughVersion,int limit){return history(work,key,throughVersion,limit);}
    @Override public List<WorkRequirement> getRequirements(String work){return snapshot(work).requirements();}
    @Override public WorkRequirementSnapshot confirmReplacements(String work,long expected,List<RequirementChange> changes,String conversation,int source,Integer proposalIndex){return replacements(work,expected,changes,conversation,source);}
    @Override public <T>T guardRequirements(String work,long expected,Supplier<T> commit){return guard(work,expected,commit);}
    @Override public ChatMessage addAssistantMessageIfRequirementsUnchanged(String work,String conversation,long expected,int expectedMessageCount,String content){return guard(work,expected,()->chats.addAssistantMessage(work,conversation,expectedMessageCount,content));}
}
