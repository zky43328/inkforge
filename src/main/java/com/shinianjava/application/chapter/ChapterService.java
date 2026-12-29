package com.shinianjava.application.chapter;

import com.shinianjava.application.memory.ChapterNoteService;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.application.persistence.OperationJournal;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.application.publication.WritingContextService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.ChapterSourceRange;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.writing.outline.OutlineVersionService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.function.Supplier;

@Service @Profile("mysql")
public final class ChapterService {
    public record Command(String operationId,int sourceMessageIndex,Display displayed){}
    public record Result(String outcome,Library library,String reply,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         HistoryUsage clarificationHistory) {
        public Result(String outcome,Library library,String reply) { this(outcome,library,reply,null); }
    }
    private final ChapterStore store;private final WorkCommitBoundary commits;private final OperationJournal journal;
    private final WritingContextService contexts;private final WorkConversationService chats;private final OutlineVersionService outlines;private final ChapterModel model;
    public ChapterService(ChapterStore store,WorkCommitBoundary commits,OperationJournal journal,WritingContextService contexts,
            WorkConversationService chats,OutlineVersionService outlines,ChapterModel model){
        this.store=store;this.commits=commits;this.journal=journal;this.contexts=contexts;this.chats=chats;this.outlines=outlines;this.model=model;
    }
    private com.shinianjava.application.memory.ChapterMemoryService memory;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void useMemory(com.shinianjava.application.memory.ChapterMemoryService memory){this.memory=memory;}
    private ChapterNoteService notes;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void useNotes(ChapterNoteService notes){this.notes=notes;}
    public Library read(String work){return store.read(work);}
    public Result execute(String work,String conversation,Command command){
        if(command==null||command.operationId()==null||!command.operationId().matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))throw conflict("章节操作编号无效");
        var result=journal.execute("CHAPTER",work,conversation,command.operationId(),command,command.sourceMessageIndex(),Result.class,()->advance(work,conversation,command));
        if (notes != null && notes.enabled()) {
            var displayed = command.displayed();
            if (displayed != null && displayed.chapterId() != null && displayed.version() != null) {
                notes.processPending(work, displayed.chapterId(), displayed.version());
            }
        } else if (memory != null) {
            memory.processPending(work);
        }
        return result;
    }
    private Result advance(String work,String conversation,Command command){
        var frozenInput=commits.inWork(work,()->{
            var context=contexts.prepare(work,conversation);var library=store.read(work);var displayed=command.displayed();
            if(displayed==null||displayed.revision()!=library.revision())throw conflict("请先刷新正文及正在查看的版本，再提出章节请求");
            if(outlines.freezeReview(work).pendingTarget()!=null)throw conflict("存在新的待审大纲，请先完成大纲审阅再写正文");
            var messages=chats.getMessages(work,conversation);
            if(command.sourceMessageIndex()!=messages.size()-1||!"user".equals(messages.get(messages.size()-1).role()))throw conflict("章节任务必须来自当前最后一条作者消息");
            if((displayed.chapterId()==null)!=(displayed.version()==null))throw conflict("章节及版本引用必须同时提供");
            if(displayed.chapterId()!=null){var doc=library.find(displayed.chapterId());if(doc==null||doc.find(displayed.version())==null)throw conflict("正在查看的章节版本不存在或不属于当前作品");}
            return new ChapterModel.Input(messages,context,library,displayed);
        });
        var input=new ChapterModel.Input(frozenInput.messages(),frozenInput.context(),frozenInput.library(),frozenInput.displayed(),
                chats.prepareMemory(work,conversation,frozenInput.messages()),memory==null?null:memory.read(work,frozenInput.library()));
        var outlineBasis=outlines.freezeReview(work);
        if(outlineBasis.pendingTarget()!=null||outlineBasis.target()==null||outlineBasis.target().version()!=input.context().outline().version())throw conflict("大纲依据已变化");
        var decision=model.interpret(input);
        requireDecisionGroundedInSource(input,command,decision);
        if(isAmbiguousDecision(decision))
            decision=new ChapterModel.Decision(ChapterModel.Action.CLARIFY,decision.quote(),"你希望先修改还是采用当前已展示的章节？请先明确一项；修改稿会再次供你审阅。",false,false,false,null);
        var doc=input.library().find(input.displayed().chapterId());
        var selected=doc==null?null:doc.find(input.displayed().version());
        var action=decision.action();
        if(action==ChapterModel.Action.DISCUSS||action==ChapterModel.Action.CLARIFY){
            String reply=action==ChapterModel.Action.DISCUSS && com.shinianjava.agent.context.StudioTurnResources.hasReference()
                    ? model.replyToDiscussion(input,decision) : decision.reply();
            if(reply==null||reply.isBlank())throw conflict("章节讨论回复为空");
            return guard(work,conversation,input,outlineBasis,()->replyAndReceipt(work,conversation,input,reply));
        }
        if(action!=ChapterModel.Action.GENERATE && selected==null)throw conflict("请先在正文面板打开要处理的章节版本");
        if((action==ChapterModel.Action.REVISE||action==ChapterModel.Action.ADOPT)
                && (doc.target()==null||selected.version()!=doc.target().version()))throw conflict("修改／采用必须指向当前待审目标，历史稿请明确恢复为新版本");
        int position=action==ChapterModel.Action.GENERATE?input.library().chapters().size()+1:doc.position();
        var preceding=input.library().chapters().stream().filter(d->d.position()<position).map(d->{
            if(d.acceptedVersion()==null||d.pendingVersion()!=null)throw conflict("前文章节尚未完成审阅，不能续写");return d.find(d.acceptedVersion());
        }).toList();
        var refs=preceding.stream().map(v->new Ref(v.chapterId(),v.version())).toList();
        var basis=new Basis(input.context().outline().version(),input.context().requirements().version(),input.context().selection().revision(),refs);
        for(var previous:preceding){
            var ownRefs=refs.subList(0,preceding.indexOf(previous));
            if(!previous.basis().equals(new Basis(basis.outlineVersion(),basis.requirementVersion(),basis.selectionRevision(),ownRefs)))throw conflict("已采用前文的创作依据已变化，请先复核并修订受影响章节");
        }
        if(action==ChapterModel.Action.ADOPT){
            if(!Objects.equals(doc.pendingVersion(),selected.version()))throw conflict("该章节没有可采用的当前待审稿");
            if(!selected.basis().equals(basis))throw conflict("该待审章节引用的创作依据已变化，请先修订");
            return guard(work,conversation,input,outlineBasis,()->{
                store.adopt(work,input.library(),doc.id(),selected.version());
                if (notes != null) notes.enqueue(selected, doc.position());
                return replyAndReceipt(work,conversation,input,"已采用第 "+doc.position()+" 章第 "+selected.version()+" 版。你可以继续修改或续写下一章。想通读已采用的章节，可以说“查看全文”。");
            });
        }
        if(action==ChapterModel.Action.GENERATE && input.library().chapters().stream().anyMatch(d->d.pendingVersion()!=null||d.acceptedVersion()==null))throw conflict("请先采用当前章节，再生成下一章");
        var earlier = action == ChapterModel.Action.GENERATE && preceding.size() > 1
                ? preceding.subList(0, preceding.size() - 1) : List.<Version>of();
        Map<Ref, ChapterNote.Adopted> frozenNotes = notes == null || earlier.isEmpty()
                ? Map.of() : notes.forContinuation(work, input.library(), earlier);
        ChapterModel.Draft draft;Integer restored=null;Basis savedBasis=basis;
        if(action==ChapterModel.Action.RESTORE){
            var old=doc.find(decision.restoreVersion());if(old==null)throw conflict("恢复目标不属于当前章节历史");
            draft=new ChapterModel.Draft(old.title(),old.content(),old.model(),old.evidence());restored=old.version();savedBasis=old.basis();
        }else {
            var generationInput = frozenNotes.isEmpty() ? input : new ChapterModel.Input(input.messages(), input.context(),
                    input.library(), input.displayed(), input.memory(), input.chapterHistory(), frozenNotes);
            draft = model.generate(generationInput, decision, preceding, selected, position);
        }
        var resultDraft=draft;var restoreVersion=restored;var actualBasis=savedBasis;
        var usedNotes = new HashMap<Ref, ChapterNote.Adopted>();
        var usage = action != ChapterModel.Action.RESTORE && draft.model() != null ? draft.model().history() : null;
        if (!frozenNotes.isEmpty() && usage != null) {
            for (var used : usage.sources()) {
                if ("NOTE".equals(used.mode())) usedNotes.put(used.source(), frozenNotes.get(used.source()));
            }
            for (var match : usage.recallMatches()) {
                if (match.modes().contains("NOTE")) usedNotes.put(match.source(), frozenNotes.get(match.source()));
            }
        }
        var usedVersions = earlier.stream().filter(v -> usedNotes.containsKey(new Ref(v.chapterId(), v.version()))).toList();
        return guard(work,conversation,input,outlineBasis,()->{
            if (!usedNotes.isEmpty() && !usedNotes.equals(notes.forContinuation(work, input.library(), usedVersions))) {
                throw conflict("续写引用的章节笔记已变化，请基于最新记忆重新发起本轮操作");
            }
            if (usage != null && !usage.recallReads().isEmpty()) {
                var current = store.read(work);
                for (var read : usage.recallReads()) requireCurrentSource(work,current,read);
            }
            if (resultDraft.clarification() != null) {
                String question = resultDraft.clarification();
                chats.addAssistantMessage(work,conversation,input.messages().size(),question);
                return journal.checkpoint(new Result("COMPLETED",store.read(work),question,usage));
            }
            var version=store.append(work,input.library(),action==ChapterModel.Action.GENERATE?null:doc.id(),conversation,command.sourceMessageIndex(),action.name(),
                    resultDraft.title(),resultDraft.content(),actualBasis,resultDraft.model(),restoreVersion,resultDraft.evidence());
            String message="第 "+position+" 章第 "+version.version()+" 版"+(action==ChapterModel.Action.RESTORE?"已从历史恢复为新的待审稿":"待审稿已生成")+"，请在「正文」中审阅；还没有替换正式稿。";
            return replyAndReceipt(work,conversation,input,message);
        });
    }
    /** 路线B 4b：作者确认后直接采用指定章节版本（跳过模型意图判定，复用与 advance 相同的依据校验与提交保护）。 */
    public Result adopt(String work,String conversation,String chapterId,int version,String operationId){
        if(operationId==null||!operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))throw conflict("章节采用编号无效");
        var doc=store.read(work).find(chapterId);
        if(doc==null||doc.find(version)==null)throw conflict("正在采用的章节版本不存在");
        // 操作必须锚定到当前会话的作者消息：追加一条作者确认消息作为来源（即“作者确认采用”）。
        int sourceIndex=chats.getMessages(work,conversation).size();
        chats.addUserMessage(work,conversation,"采用第 "+doc.position()+" 章第 "+version+" 版");
        return journal.execute("CHAPTER_ADOPT",work,conversation,operationId,
                Map.of("chapterId",chapterId,"version",version),sourceIndex,Result.class,
                ()->adoptInternal(work,conversation,chapterId,version));
    }
    private Result adoptInternal(String work,String conversation,String chapterId,int version){
        var frozen=commits.inWork(work,()->{
            var context=contexts.prepare(work,conversation);var library=store.read(work);
            if(outlines.freezeReview(work).pendingTarget()!=null)throw conflict("存在新的待审大纲，请先完成大纲审阅再采用正文");
            var messages=chats.getMessages(work,conversation);
            var doc=library.find(chapterId);
            if(doc==null||doc.find(version)==null)throw conflict("正在采用的章节版本不存在");
            return new ChapterModel.Input(messages,context,library,new Display(chapterId,version,library.revision()));
        });
        var input=new ChapterModel.Input(frozen.messages(),frozen.context(),frozen.library(),frozen.displayed(),
                chats.prepareMemory(work,conversation,frozen.messages()),memory==null?null:memory.read(work,frozen.library()));
        var outlineBasis=outlines.freezeReview(work);
        if(outlineBasis.pendingTarget()!=null||outlineBasis.target()==null||outlineBasis.target().version()!=input.context().outline().version())
            throw conflict("大纲依据已变化");
        var doc=input.library().find(chapterId);var selected=doc.find(version);
        if(!Objects.equals(doc.pendingVersion(),selected.version()))throw conflict("该章节没有可采用的当前待审稿");
        int position=doc.position();
        var preceding=input.library().chapters().stream().filter(d->d.position()<position).map(d->{
            if(d.acceptedVersion()==null||d.pendingVersion()!=null)throw conflict("前文章节尚未完成审阅，不能采用后续章节");
            return d.find(d.acceptedVersion());}).toList();
        var refs=preceding.stream().map(v->new Ref(v.chapterId(),v.version())).toList();
        var basis=new Basis(input.context().outline().version(),input.context().requirements().version(),
                input.context().selection().revision(),refs);
        for(var previous:preceding){
            var ownRefs=refs.subList(0,preceding.indexOf(previous));
            if(!previous.basis().equals(new Basis(basis.outlineVersion(),basis.requirementVersion(),basis.selectionRevision(),ownRefs)))
                throw conflict("已采用前文的创作依据已变化，请先复核并修订受影响章节");
        }
        if(!selected.basis().equals(basis))throw conflict("该待审章节引用的创作依据已变化，请先修订");
        return guard(work,conversation,input,outlineBasis,()->{
            store.adopt(work,input.library(),doc.id(),selected.version());
            if(notes!=null)notes.enqueue(selected,doc.position());
            return replyAndReceipt(work,conversation,input,"已采用第 "+position+" 章第 "+selected.version()+" 版。你可以继续修改或续写下一章。");
        });
    }
    private static void requireCurrentSource(String work, Library current, SourceRange read) {
        var chapter = current.find(read.source().chapterId());
        var version = chapter == null ? null : chapter.find(read.source().version());
        if (!ChapterSourceRange.adopted(chapter,version) || !work.equals(version.workId())
                || !ChapterDigest.hash(version).equals(read.sourceHash()))
            throw conflict("续写回查的采用版原文已变化，请重新发起本轮操作");
    }
    private <T>T guard(String work,String conversation,ChapterModel.Input input,com.shinianjava.writing.outline.OutlineReviewSnapshot outlineBasis,Supplier<T> commit){
        return commits.inWork(work,()->contexts.commitIfCurrent(work,conversation,input.context(),()->
            chats.commitIfMessagesUnchanged(work,conversation,input.messages(),()->{
                outlines.requireUnchanged(outlineBasis);store.requireRevision(work,input.library().revision());
                if(memory!=null&&input.chapterHistory()!=null&&!input.chapterHistory().equals(memory.inspect(work,input.library())))
                    throw conflict("生成依据中的章节记忆已变化，请基于最新记忆重新发起本轮操作");
                return commit.get();
            })));
    }
    private Result replyAndReceipt(String work,String conversation,ChapterModel.Input input,String reply){
        chats.addAssistantMessage(work,conversation,input.messages().size(),reply);
        return journal.checkpoint(new Result("COMPLETED",store.read(work),reply));
    }
    /** 章节动作必须能锚定到“当前最后一条作者消息”里出现过的原文引用，否则视为无来源。 */
    private static void requireDecisionGroundedInSource(ChapterModel.Input input,Command command,ChapterModel.Decision decision){
        if(decision==null||decision.action()==null||decision.quote()==null||decision.quote().isBlank()
                ||!input.messages().get(command.sourceMessageIndex()).content().contains(decision.quote()))
            throw conflict("章节动作缺少当前作者来源");
    }
    /**
     * 判定模型的章节决策是否“含糊或自相矛盾”，需要先向作者澄清：
     * 既要修改又要采用、或采用时没有显式采用信号、或修改时没有修改请求等。
     */
    private static boolean isAmbiguousDecision(ChapterModel.Decision decision){
        var action=decision.action();
        boolean mutation=action!=ChapterModel.Action.DISCUSS&&action!=ChapterModel.Action.CLARIFY;
        boolean conflictingRequest=decision.hasConditions()
                ||(decision.explicitAdoption()&&decision.hasRevisionRequest())
                ||(action!=ChapterModel.Action.ADOPT&&decision.explicitAdoption())
                ||(action!=ChapterModel.Action.REVISE&&decision.hasRevisionRequest());
        boolean adoptionWithoutExplicit=action==ChapterModel.Action.ADOPT&&!decision.explicitAdoption();
        boolean revisionWithoutRequest=action==ChapterModel.Action.REVISE&&!decision.hasRevisionRequest();
        return (mutation&&conflictingRequest)||adoptionWithoutExplicit||revisionWithoutRequest;
    }
    private static ResponseStatusException conflict(String text){return new ResponseStatusException(HttpStatus.CONFLICT,text);}
}
