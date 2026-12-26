package com.shinianjava.writing.outline.storage;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.MySqlOperationJournal;
import com.shinianjava.application.persistence.*;
import com.shinianjava.conversation.storage.MySqlConversationStore;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.requirement.storage.RequirementMapper;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.platform.storage.PlatformMapper;
import com.shinianjava.writing.work.storage.WorkMapper;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import java.util.*;
import java.util.function.Supplier;
import tools.jackson.databind.ObjectMapper;
@Service @Profile("mysql")
public class MySqlOutlineStore implements OutlineRepository {
    private final OutlineMapper mapper;
    private final PlatformMapper platforms;
    private final RequirementMapper requirements;
    private final MySqlConversationStore chats;
    private final WorkMapper works;
    private final MySqlCommitBoundary boundary;
    @Autowired
    private MySqlOperationJournal journal;
    private final ObjectMapper json=new ObjectMapper();
    public MySqlOutlineStore(OutlineMapper mapper,PlatformMapper platforms,RequirementMapper requirements,MySqlConversationStore chats,WorkMapper works,MySqlCommitBoundary boundary){this.mapper=mapper;this.platforms=platforms;this.requirements=requirements;this.chats=chats;this.works=works;this.boundary=boundary;}
    public List<OutlineVersion> history(String work){return List.copyOf(mapper.history(work));}
    public OutlineVersion accepted(String work){return mapper.accepted(work);}
    public OutlineVersion pending(String work){return mapper.pending(work);}
    public <T>T guard(String work,List<OutlineVersion> expected,Supplier<T> commit){return boundary.inWork(work,()->{
        if(!history(work).equals(expected))throw new IllegalStateException("大纲审阅依据已变化，请重新查看后再审阅");
        return commit.get();
    });}
    public OutlineVersion create(String work,String content,int source){return boundary.inWork(work,()->{
        if(content==null||content.isBlank()||source<0)throw new IllegalArgumentException("大纲内容和来源无效");
        var provenance=DatabaseSourceScope.current();
        if(provenance==null||!work.equals(provenance.work()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"mysql模式创建大纲必须提供sourceConversationId，不推测消息归属");
        var messages=chats.messages(work,provenance.conversation());
        if(source>=messages.size()||!"user".equals(messages.get(source).role()))throw new IllegalArgumentException("大纲来源必须是作者消息");
        var history=history(work);
        int version=history.isEmpty()?1:Math.addExact(history.get(history.size()-1).version(),1);
        var base=pending(work);if(base==null)base=accepted(work);
        var value=new OutlineVersion(work,version,content,OutlineVersionStatus.PENDING_REVIEW,source);
        mapper.insert(value,provenance.conversation(),requirements.version(work),base==null?null:base.version());
        mapper.pendingHead(work,version);works.touch(work);journal.effect();return value;
    });}
    public OutlineVersion accept(String work,int version){return boundary.inWork(work,()->{
        var target=pending(work);
        if(target==null||target.version()!=version||target.status()!=OutlineVersionStatus.PENDING_REVIEW)throw new IllegalStateException("只能采用当前待审大纲");
        mapper.supersede(work);mapper.accept(work,version);mapper.acceptedHead(work,version);works.touch(work);journal.effect();
        return accepted(work);
    });}
    public List<PlatformSelection> selections(String work){return platforms.history(work).stream().map(row->new PlatformSelection(row.workId(),row.revision(),row.platformId(),row.profileId(),json.readValue(row.skillJson(),PlatformSelection.SkillBinding.class),row.outlineVersion(),row.requirementVersion(),new PlatformSelection.Source(row.mode(),row.conversation(),row.source(),row.operation()))).toList();}
    public PlatformSelection selection(String work){var history=selections(work);return history.isEmpty()?null:history.get(history.size()-1);}
    public PlatformSelection select(String work,List<OutlineVersion> expected,long revision,PlatformSelection proposed){return guard(work,expected,()->{
        var current=selection(work);var outline=accepted(work);
        long actual=current==null?0:current.revision();
        if(proposed==null||!work.equals(proposed.workId())||outline==null||outline.version()!=proposed.acceptedOutlineVersion()||actual!=revision||proposed.revision()!=revision+1||requirements.version(work)!=proposed.requirementVersion())throw new IllegalStateException("平台选择依据已变化");
        chats.find(work,proposed.source().conversationId());
        if(proposed.source().sourceMessageIndex()!=null){var messages=chats.messages(work,proposed.source().conversationId());int index=proposed.source().sourceMessageIndex();if(index>=messages.size()||!"user".equals(messages.get(index).role()))throw new IllegalArgumentException("平台来源必须是作者消息");}
        var s=proposed.source();
        platforms.insert(new PlatformMapper.Row(work,proposed.revision(),proposed.platformId(),proposed.profileId(),proposed.acceptedOutlineVersion(),proposed.requirementVersion(),s.mode(),s.conversationId(),s.sourceMessageIndex(),s.operationId(),json.writeValueAsString(proposed.skill())));
        platforms.moveHead(work,proposed.revision());works.touch(work);journal.effect();return proposed;
    });}

    @Override public void requireUnchanged(String work,List<OutlineVersion> expected){guard(work,expected,()->null);}
    @Override public OutlineVersion createIfUnchanged(String work,List<OutlineVersion> expected,String content,int source){return guard(work,expected,()->create(work,content,source));}
    @Override public OutlineVersion acceptIfUnchanged(String work,List<OutlineVersion> expected,int version){return guard(work,expected,()->accept(work,version));}
    @Override public PlatformSelection selectIfUnchanged(String work,List<OutlineVersion> expected,long revision,PlatformSelection proposed){return select(work,expected,revision,proposed);}
}
