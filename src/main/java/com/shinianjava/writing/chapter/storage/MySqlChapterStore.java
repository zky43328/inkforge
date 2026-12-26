package com.shinianjava.writing.chapter.storage;

import com.shinianjava.application.persistence.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.storage.WorkMapper;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.PlotPlan;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;
import java.util.*;

@Service @Profile("mysql")
public class MySqlChapterStore implements ChapterStore {
    private final ChapterMapper mapper; private final MySqlCommitBoundary commits;
    private final WorkMapper works; private final MySqlOperationJournal journal; private final WorkConversationService chats;
    private final ObjectMapper json=new ObjectMapper();
    private final com.shinianjava.memory.chapter.ChapterMemoryStore memory;
    public MySqlChapterStore(ChapterMapper mapper,MySqlCommitBoundary commits,WorkMapper works,MySqlOperationJournal journal,WorkConversationService chats,com.shinianjava.memory.chapter.ChapterMemoryStore memory) {
        this.mapper=mapper;this.commits=commits;this.works=works;this.journal=journal;this.chats=chats;this.memory=memory;
    }
    @Override
    public Library read(String work) { return commits.inWork(work,()->{
        var rows=mapper.versions(work);
        return new Library(mapper.revision(work),mapper.heads(work).stream().map(h->new Document(work,h.id(),h.position(),h.acceptedVersion(),h.pendingVersion(),
                rows.stream().filter(v->v.chapterId().equals(h.id())).map(this::decode).toList())).toList());
    }); }
    @Override
    public void requireRevision(String work,long expected) { if(mapper.revision(work)!=expected)throw conflict("章节依据已变化，请重新查看正文"); }
    @Override
    public Version append(String work,Library expected,String chapter,String conversation,int source,String kind,
            String title,String content,Basis basis,ModelInfo model,Integer restoredFrom,List<PlotPlan.Evidence> evidence) {
        return commits.inWork(work,()->{
            requireRevision(work,expected.revision());
            if(title==null||title.isBlank()||title.length()>200||content==null||content.isBlank()||content.length()>60000)throw conflict("章节标题或正文为空、或超过本轮长度预算");
            var messages=chats.getMessages(work,conversation);
            if(source<0||source>=messages.size()||!"user".equals(messages.get(source).role()))throw conflict("章节来源必须是同作品的作者消息");
            String chapterId=chapter;
            var doc=chapter==null?null:expected.find(chapter);
            if(chapter!=null&&doc==null)throw conflict("章节不属于当前作品");
            if(doc==null){
                if(!"GENERATE".equals(kind)||expected.chapters().stream().anyMatch(d->d.pendingVersion()!=null||d.acceptedVersion()==null))throw conflict("请先审阅并采用前一章，再续写下一章");
                chapterId=UUID.randomUUID().toString();mapper.insertHead(new ChapterMapper.Head(work,chapterId,expected.chapters().size()+1,null,null));
            }
            int version=doc==null?1:doc.versions().get(doc.versions().size()-1).version()+1;
            Integer base=doc==null?null:doc.target().version();
            var row=new ChapterMapper.Row(work,chapterId,version,title,content,kind,base,restoredFrom,conversation,source,
                    basis.outlineVersion(),basis.requirementVersion(),basis.selectionRevision(),json.writeValueAsString(basis.preceding()),model==null?null:json.writeValueAsString(model),
                    evidence.isEmpty()?null:json.writeValueAsString(evidence));
            mapper.insertVersion(row);mapper.pending(work,chapterId,version);changed(work);return decode(row);
        });
    }
    @Override
    public Version adopt(String work,Library expected,String chapter,int version) { return commits.inWork(work,()->{
        requireRevision(work,expected.revision());var doc=expected.find(chapter);
        if(doc==null||!Objects.equals(doc.pendingVersion(),version))throw conflict("只能采用正在审阅的当前待审章节版本");
        mapper.adopt(work,chapter,version);
        memory.invalidateFrom(work,doc.position());memory.enqueue(doc.find(version),doc.position());
        changed(work);return doc.find(version);
    }); }
    private void changed(String work){mapper.increase(work);works.touch(work);journal.effect();}
    private Version decode(ChapterMapper.Row row){return new Version(row.workId(),row.chapterId(),row.version(),row.title(),row.content(),row.changeKind(),
            row.baseVersion(),row.restoredFromVersion(),row.sourceConversationId(),row.sourceMessageIndex(),
            new Basis(row.outlineVersion(),row.requirementVersion(),row.selectionRevision(),Arrays.asList(json.readValue(row.precedingJson(),Ref[].class))),
            row.modelJson()==null?null:json.readValue(row.modelJson(),ModelInfo.class),
            row.evidenceJson()==null?List.of():Arrays.asList(json.readValue(row.evidenceJson(),PlotPlan.Evidence[].class)));}
    private static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
