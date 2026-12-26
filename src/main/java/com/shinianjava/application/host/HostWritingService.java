package com.shinianjava.application.host;

import com.shinianjava.application.host.HostModels.*;
import com.shinianjava.application.persistence.*;
import com.shinianjava.application.publication.*;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.agent.context.WritingContextAssembler;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.PlotPlan;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Host supplies prose and explicit commands. No inference or model call occurs at this boundary. */
@Service @Profile("mysql")
@ConditionalOnProperty(name="agent.host.enabled",havingValue="true")
public class HostWritingService {
    private final WorkCommitBoundary commits;
    private final OperationJournal journal;
    private final WorkService works;
    private final WorkConversationService chats;
    private final OutlineVersionService outlines;
    private final WorkRequirementService requirements;
    private final ChapterStore chapters;
    private final PublicationService publication;
    private final PlatformProfileCatalog catalog;
    private final WritingContextService contexts;
    private final WritingSnapshotService snapshots;
    private final ObjectMapper json = new ObjectMapper();

    public HostWritingService(WorkCommitBoundary commits,OperationJournal journal,WorkService works,
            WorkConversationService chats,OutlineVersionService outlines,WorkRequirementService requirements,
            ChapterStore chapters,PublicationService publication,PlatformProfileCatalog catalog,
            WritingContextService contexts,WritingSnapshotService snapshots) {
        this.commits=commits;this.journal=journal;this.works=works;this.chats=chats;this.outlines=outlines;
        this.requirements=requirements;this.chapters=chapters;this.publication=publication;this.catalog=catalog;
        this.contexts=contexts;this.snapshots=snapshots;
    }
    public Context read(String work,String conversation) {
        return commits.inWork(work,()->{
            var messages=chats.getMessages(work,conversation);
            var history=outlines.getHistory(work);
            var required=requirements.getSnapshot(work);
            var setup=publication.setup(work,conversation);
            var library=chapters.read(work);
            var basis=new HostModels.Basis(work,conversation,messages.size(),digest(history),required.version(),
                    setup.basis().selectionRevision(),library.revision());
            // The source catalog validates file hashes when loading. Reconfirm changed platform rules before writing.
            var skill="READY_FOR_CHAPTER_SETUP".equals(setup.stage())?catalog.load(setup.selection().profileId()):null;
            return new Context(works.getById(work),basis,messages,history,required,setup,library,skill);
        });
    }
    public Receipt get(String work,String conversation,String id) {
        chats.getForWork(work,conversation);
        return journal.read("HOST",work,conversation,id,Receipt.class);
    }
    public Receipt execute(String work,String conversation,Command command) {
        validate(command);
        chats.getForWork(work,conversation);
        return journal.execute("HOST",work,conversation,command.operationId(),command,null,Receipt.class,()->
            commits.inWork(work,()->{
                var current=read(work,conversation);
                if(!current.basis().equals(command.expected()))throw conflict("BASIS_CHANGED：作品或会话已变化，请重新读取后决定，不能自动覆盖");
                // Author input, draft, assistant acknowledgement and receipt commit together.
                int source=current.messages().size();
                chats.addUserMessage(work,conversation,command.authorMessage());
                return chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),source,()->
                    apply(work,conversation,current,command,source));
            }));
    }
    private Receipt apply(String work,String conversation,Context current,Command c,int source) {
        Integer saved=null;String chapter=null;String reply;
        var frozen=new OutlineReviewSnapshot(work,current.outlines());
        switch(c.action()) {
            case DISCUSS -> reply=c.content();
            case OUTLINE_DRAFT -> {
                saved=outlines.createPendingIfUnchanged(frozen,c.content(),source).version();
                reply="Codex 提交的大纲第 "+saved+" 版待审稿已保存，请在右侧审阅。";
            }
            case OUTLINE_ADOPT -> {
                if(frozen.pendingTarget()==null || frozen.pendingTarget().version()!=c.version())
                    throw conflict("采用必须指向当前待审大纲的具体版本");
                saved=outlines.acceptIfUnchanged(frozen).version();
                reply="已采用大纲第 "+saved+" 版。可以在 Codex 中讨论平台与下一步。";
            }
            case REQUIREMENT_SET -> {
                requirements.confirm(work,c.key(),c.value(),conversation,source);
                reply="已保存作者明确确认的要求："+c.key()+"。";
            }
            case PLATFORM_SELECT -> {
                if(frozen.pendingTarget()!=null || frozen.target()==null)throw conflict("请先采用当前大纲");
                var skill=catalog.load(c.profileId());
                var selection=new PlatformSelection(work,current.basis().selectionRevision()+1,"zhihu_yanxuan",
                        c.profileId(),WritingContextAssembler.binding(skill),frozen.target().version(),
                        current.basis().requirementVersion(),new PlatformSelection.Source("OPTION",conversation,null,c.operationId()));
                try { snapshots.selectPlatformIfUnchanged(work,current.outlines(),current.basis().selectionRevision(),selection); }
                catch(java.io.IOException failure) { throw new IllegalStateException("平台保存失败",failure); }
                reply="平台已保存。Codex 可读取对应 Skill，继续写待审正文。";
            }
            default -> {
                if(frozen.pendingTarget()!=null)throw conflict("请先审阅待审大纲");
                var context=contexts.prepare(work,conversation);
                var library=current.chapters();
                var doc=c.chapterId()==null?null:library.find(c.chapterId());
                if(c.chapterId()!=null && doc==null)throw conflict("章节不属于当前作品");
                if(c.action()!=Action.CHAPTER_DRAFT && doc==null)throw conflict("请指定章节与版本");
                if(c.action()==Action.CHAPTER_DRAFT && doc!=null && !Objects.equals(c.version(),doc.target().version()))
                    throw conflict("修订必须指向当前待审稿或当前采用稿");
                int position=doc==null?library.chapters().size()+1:doc.position();
                var preceding=library.chapters().stream().filter(d->d.position()<position).map(d->{
                    if(d.pendingVersion()!=null || d.acceptedVersion()==null)throw conflict("请先采用前文章节");
                    return d.find(d.acceptedVersion());
                }).toList();
                var refs=preceding.stream().map(v->new Ref(v.chapterId(),v.version())).toList();
                var basis=new com.shinianjava.writing.chapter.ChapterModels.Basis(context.outline().version(),
                        context.requirements().version(),context.selection().revision(),refs);
                for(int i=0;i<preceding.size();i++) {
                    var expected=new com.shinianjava.writing.chapter.ChapterModels.Basis(basis.outlineVersion(),
                            basis.requirementVersion(),basis.selectionRevision(),refs.subList(0,i));
                    if(!preceding.get(i).basis().equals(expected))throw conflict("前文章节的创作依据已变化，请先修订");
                }
                if(c.action()==Action.CHAPTER_ADOPT) {
                    var target=doc.find(c.version());
                    if(target==null || !Objects.equals(doc.pendingVersion(),c.version()) || !target.basis().equals(basis))
                        throw conflict("只能采用依据仍有效的当前待审章节");
                    chapters.adopt(work,library,doc.id(),c.version());saved=c.version();chapter=doc.id();
                    reply="已采用第 "+position+" 章第 "+saved+" 版。";
                } else {
                    String title=c.title(),content=c.content(),kind=doc==null?"GENERATE":"REVISE";
                    var evidence=c.evidence()==null?List.<PlotPlan.Evidence>of():c.evidence();
                    Integer restored=null;ModelInfo model=null;
                    if(c.action()==Action.CHAPTER_RESTORE) {
                        var old=doc.find(c.version());if(old==null)throw conflict("恢复版本不存在");
                        title=old.title();content=old.content();evidence=old.evidence();basis=old.basis();model=old.model();
                        restored=old.version();kind="RESTORE";
                    } else {
                        var nodes=PlotPlan.read(context.outline().content());
                        for(var item:evidence)if(item==null || !PlotPlan.matches(item,nodes,content))
                            throw bad("情节编号或对应的正文原句无效");
                    }
                    var version=chapters.append(work,library,doc==null?null:doc.id(),conversation,source,kind,
                            title,content,basis,model,restored,evidence);
                    saved=version.version();chapter=version.chapterId();
                    reply="第 "+position+" 章第 "+saved+" 版待审稿已保存，尚未采用。";
                }
            }
        }
        chats.addAssistantMessage(work,conversation,chats.getMessages(work,conversation).size(),reply);
        return journal.checkpoint(new Receipt(c.operationId(),"COMPLETED",c.action(),saved,chapter,read(work,conversation).basis(),reply));
    }
    private void validate(Command c) {
        if(c==null || c.operationId()==null || !c.operationId().matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                || c.expected()==null || c.action()==null)throw bad("请求缺少操作编号、读取依据或动作");
        requireText(c.authorMessage(),12000,"作者原话");
        if(c.action()==Action.DISCUSS || c.action()==Action.OUTLINE_DRAFT || c.action()==Action.CHAPTER_DRAFT)
            requireText(c.content(),c.action()==Action.DISCUSS?24000:60000,"完整内容");
        if(c.action()==Action.CHAPTER_DRAFT) {
            requireText(c.title(),200,"章节标题");
            if(c.chapterId()==null && c.version()!=null || c.chapterId()!=null && c.version()==null)throw bad("章节和版本必须同时提供");
        }
        if((c.action()==Action.OUTLINE_ADOPT || c.action()==Action.CHAPTER_ADOPT || c.action()==Action.CHAPTER_RESTORE)
                && (c.version()==null || c.version()<1))throw bad("必须明确指定版本");
        if(c.action()==Action.PLATFORM_SELECT) {
            requireText(c.profileId(),100,"平台编号");
            if(catalog.options().stream().noneMatch(o->o.profileId().equals(c.profileId())))throw bad("不支持的平台");
        }
        if(c.action()!=Action.DISCUSS && c.action()!=Action.OUTLINE_DRAFT && c.action()!=Action.CHAPTER_DRAFT
                && c.content()!=null)throw bad("采用、恢复和选择命令不能同时携带修改稿");
        if(c.action()==Action.REQUIREMENT_SET) {
            requireText(c.key(),128,"要求名称");requireText(c.value(),2000,"要求内容");
            if(!c.authorMessage().contains(c.value()))throw bad("要求内容必须来自作者原话，不能将助手推测写为要求");
        }
        if(c.evidence()!=null && c.evidence().size()>100)throw bad("情节关联数量过多");
    }
    private static void requireText(String text,int max,String label) {
        if(text==null || text.isBlank() || text.length()>max)throw bad(label+"为空或超过长度限制");
    }
    private String digest(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}
    }
    private static ResponseStatusException conflict(String text){return new ResponseStatusException(HttpStatus.CONFLICT,text);}
    private static ResponseStatusException bad(String text){return new ResponseStatusException(HttpStatus.BAD_REQUEST,text);}
}
