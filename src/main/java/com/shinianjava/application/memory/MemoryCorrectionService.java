package com.shinianjava.application.memory;

import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.StoryIdentityCatalog;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.function.*;

/** Models propose; the author authorizes. All effects and the caller's receipt share one short transaction. */
@Service @Profile("mysql")
public final class MemoryCorrectionService {
 public record Outcome(String code,String text){}
 public record Audit(MemoryCorrection correction,boolean effective){}
 private final MemoryCorrectionStore corrections;private final ChapterMemoryStore tasks;private final ChapterMemoryRecallService recall;
 private final ChapterNoteService notes;private final ChapterNoteGenerator noteGenerator;
 private final ChapterMemoryService memory;private final WorkCommitBoundary commits;private final MemoryTurnInterpreter interpreter;private final MemoryCorrectionGenerator generator;
 public MemoryCorrectionService(MemoryCorrectionStore corrections,ChapterMemoryStore tasks,ChapterMemoryRecallService recall,
  ChapterMemoryService memory,WorkCommitBoundary commits,MemoryTurnInterpreter interpreter,MemoryCorrectionGenerator generator,
  ChapterNoteService notes,ChapterNoteGenerator noteGenerator){
  this.corrections=corrections;this.tasks=tasks;this.recall=recall;this.memory=memory;this.commits=commits;this.interpreter=interpreter;this.generator=generator;this.notes=notes;this.noteGenerator=noteGenerator;
 }
 public MemoryTurnInterpreter.Pending pending(String work,String conversation){return pending(corrections.pending(work,conversation));}
 private static MemoryTurnInterpreter.Pending pending(MemoryCorrection p){return p==null?null:new MemoryTurnInterpreter.Pending(p.id(),p.position(),p.version(),p.reviewMessageIndex(),p.reviewText(),p.chapterNote());}
 public List<Audit> history(String work,int offset,int limit){
  if(offset<0||offset>10000||limit<1||limit>20)throw conflict("历史分页超出范围");
  return commits.inWork(work,()->{var frozen=recall.freeze(work);return corrections.list(work,offset,limit).stream().map(c->new Audit(c,effective(c,frozen))).toList();});
 }
 public Audit get(String work,String id){return commits.inWork(work,()->{var c=corrections.find(work,id);if(c==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"未找到本作品的记忆纠正");return new Audit(c,effective(c,recall.freeze(work)));});}
 private boolean effective(MemoryCorrection c,ChapterMemoryRecallService.Frozen f){
  if(!"APPLIED".equals(c.state()))return false;
  if(c.chapterNote()){
   var doc=f.library().find(c.chapterId());var source=doc==null?null:doc.find(c.version());
   return source!=null&&c.sourceHash().equals(ChapterDigest.hash(source))&&c.afterNote().equals(currentNote(f.library(),source));
  }
  return c.after().equals(f.memory().find(c.chapterId(),c.version()));
 }
 private ChapterNote currentNote(Library library,Version source){
  var adopted=notes.forContinuation(source.workId(),library,List.of(source)).get(new Ref(source.chapterId(),source.version()));
  return adopted==null?null:new ChapterNote(adopted.note(),adopted.evidence());
 }
 private record NoteProposal(Document chapter,Version source,ChapterNote before,ChapterNote after,String preview){}
 private NoteProposal proposeNote(ChapterMemoryRecallService.Frozen frozen,int position,String request){
  var chapter=target(frozen,position);var source=chapter.find(chapter.acceptedVersion());
  var before=currentNote(frozen.library(),source);
  if(before==null)throw conflict("这一章没有当前有效的章节笔记，请核对当前采用版及笔记状态");
  ChapterNote after;
  try {after=noteGenerator.correct(source,before,request);}
  catch(com.shinianjava.llm.ModelCallException e){throw e.atStage(com.shinianjava.llm.ModelCallException.Stage.MEMORY_CORRECTION);}
  catch(InterruptedException e){Thread.currentThread().interrupt();throw com.shinianjava.llm.ModelCallException.diagnosed(com.shinianjava.llm.ModelCallException.FailureCode.MODEL_INTERRUPTED,"章节笔记纠正中断，候选没有保存").atStage(com.shinianjava.llm.ModelCallException.Stage.MEMORY_CORRECTION);}
  catch(Exception e){throw com.shinianjava.llm.ModelCallException.diagnosed(com.shinianjava.llm.ModelCallException.FailureCode.MODEL_CALL_FAILED,"章节笔记纠正未通过生成或原文引用校验，候选没有保存").atStage(com.shinianjava.llm.ModelCallException.Stage.MEMORY_CORRECTION);}
  if(before.equals(after))throw conflict("候选与现有笔记相同，请指出需要纠正的表述");
  var preview=new StringBuilder("第 ").append(position).append(" 章 v").append(source.version())
   .append(" 章节笔记纠正待审。请确认或拒绝。\n\n原笔记\n\n").append(before.note())
   .append("\n\n拟改笔记\n\n").append(after.note()).append("\n\n采用版原文出处\n");
  for(var ref:after.evidence())preview.append("\n- ").append(ref.start()).append("–").append(ref.end()).append(" · ")
   .append(source.content(),ref.start(),ref.end());
  return new NoteProposal(chapter,source,before,after,preview.toString());
 }
 /** A null result means clarification through the independent dialogue model, outside this service's transactions. */
 public <T> T execute(String work,String conversation,String operation,List<ChatMessage> messages,ConversationMemory.Window window,
   Function<Supplier<T>,T> guard,Function<Outcome,T> finish){
  if(messages.isEmpty()||!"user".equals(messages.get(messages.size()-1).role()))throw conflict("缺少当前作者消息");
  int source=messages.size()-1;String note=messages.get(source).content();
  var frozen=recall.freeze(work);var open=corrections.pending(work,conversation);
  var decision=interpreter.interpret(new MemoryTurnInterpreter.Input(messages,window,frozen.library().directory(),pending(open)));
  validate(decision,note,open);
  if(decision.action()==MemoryTurnInterpreter.Action.DISCUSS)return null;
  if(decision.action()==MemoryTurnInterpreter.Action.PROPOSE||decision.action()==MemoryTurnInterpreter.Action.PROPOSE_NOTE){
   var waiting=corrections.pending(work,null);
   if(waiting!=null)return commits.inWork(work,()->guard.apply(()->finish.apply(new Outcome("AWAITING_CONFIRMATION",conversation.equals(waiting.conversationId())?"已有以下待确认纠正，本轮没有另生成提案。请先确认或拒绝：\n\n"+waiting.reviewText():"本作品在另一个会话有待确认的记忆纠正，请先在原会话确认或拒绝。"))));
  }
  var noteProposal=decision.action()==MemoryTurnInterpreter.Action.PROPOSE_NOTE
   ?proposeNote(frozen,decision.chapterPosition(),note):null;
  ChapterDigest candidate=null;Version original=null;Document document=null;String review=null;
  if(decision.action()==MemoryTurnInterpreter.Action.PROPOSE&&open==null){
   document=target(frozen,decision.chapterPosition());original=document.find(document.acceptedVersion());
   var entry=frozen.memory().find(document.id(),original.version());
   if(entry==null||entry.story()==null||!ChapterDigest.PROTOCOL.equals(entry.protocol()))throw conflict("这一章还没有当前有效的结构化记忆，请先明确提取或重试");
   var catalog=commits.inWork(work,()->{recall.requireUnchanged(frozen);return StoryIdentityCatalog.forSource(work,target(frozen,decision.chapterPosition()).find(target(frozen,decision.chapterPosition()).acceptedVersion()),frozen.library(),tasks.list(work));});
   var prior=KnowledgeTransitionContext.before(original,frozen.library(),frozen.memory());
   try {candidate=generator.generate(original,entry,catalog,note,prior);prior.validate(original,candidate);}
   catch(com.shinianjava.llm.ModelCallException e){throw e.atStage(com.shinianjava.llm.ModelCallException.Stage.MEMORY_CORRECTION);}
   catch(InterruptedException e){Thread.currentThread().interrupt();throw com.shinianjava.llm.ModelCallException.diagnosed(com.shinianjava.llm.ModelCallException.FailureCode.MODEL_INTERRUPTED,"记忆纠正中断，候选没有保存").atStage(com.shinianjava.llm.ModelCallException.Stage.MEMORY_CORRECTION);}
   catch(Exception e){throw com.shinianjava.llm.ModelCallException.diagnosed(com.shinianjava.llm.ModelCallException.FailureCode.MODEL_CALL_FAILED,"记忆纠正生成未完成，候选没有保存").atStage(com.shinianjava.llm.ModelCallException.Stage.MEMORY_CORRECTION);}
   if(candidate==null||candidate.story()==null||!ChapterDigest.PROTOCOL.equals(candidate.protocol())||!candidate.matches(original)
    ||new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(candidate).length>ChapterDigest.MAX_BYTES)throw conflict("纠正结果没有通过原文与预算校验");
   // Existing names and aliases retain their stable identity, even when a test/provider supplies a candidate directly.
   var knownIds=catalog.stream().map(StoryIdentityCatalog.Identity::id).collect(java.util.stream.Collectors.toSet());
   for(var c:candidate.story().characters())if(!knownIds.contains(c.id())){
    long matches=catalog.stream().filter(known->known.name().equals(c.name())||known.aliases().contains(c.name())).count();
    if(matches==1)throw conflict("纠正不能重建已有角色身份；若是同名新人物，请先核对原文身份");
   }
   review=MemoryCorrectionReview.render(document.position(),original.version(),entry,candidate);
  }
  if(decision.action()==MemoryTurnInterpreter.Action.REEXTRACT){
   var doc=target(frozen,decision.chapterPosition());var originalVersion=doc.find(doc.acceptedVersion());
   guard.apply(()->{recall.requireUnchanged(frozen);return null;});
   var result=memory.process(work,doc.id(),originalVersion.version(),"memory:"+UUID.nameUUIDFromBytes(operation.getBytes(java.nio.charset.StandardCharsets.UTF_8)),true);
   return commits.inWork(work,()->guard.apply(()->finish.apply(new Outcome(result.outcome(),"第 "+doc.position()+" 章记忆重新提取："+result.outcome()+"。正文和采用版本保持原样；失败不会自动重试，已确认的成功纠正也不会被普通重试覆盖。"))));
  }
  final var proposed=candidate;final var originalSource=original;final var doc=document;final var preview=review;
  return commits.inWork(work,()->guard.apply(()->{
   Outcome outcome;
   switch(decision.action()){
    case PROPOSE_NOTE -> {
     var p=noteProposal;
     var now=recall.freeze(work);
     if(corrections.pending(work,null)!=null)throw conflict("已有待确认纠正，请先在原会话处理");
     if(!p.before().equals(currentNote(now.library(),p.source())))throw conflict("章节或笔记已变化，请重新提出纠正");
     var proposal=new MemoryCorrection(work,UUID.randomUUID().toString(),conversation,operation,p.chapter().id(),
      p.source().version(),p.chapter().position(),ChapterDigest.hash(p.source()),now.library().revision(),
      MemoryCorrection.hash(p.before()),source,source+1,note,p.preview(),null,null,"PROPOSED",null,p.before(),p.after());
     corrections.insert(proposal);outcome=new Outcome("PROPOSED",p.preview());
    }
    case PROPOSE -> {
     var any=corrections.pending(work,null);
     if(any!=null)throw conflict("已有待确认纠正，请先在原会话处理");
     else {
      recall.requireUnchanged(frozen);
      var entry=frozen.memory().find(doc.id(),originalSource.version());
      var proposal=new MemoryCorrection(work,UUID.randomUUID().toString(),conversation,operation,doc.id(),originalSource.version(),doc.position(),ChapterDigest.hash(originalSource),frozen.library().revision(),MemoryCorrection.hash(frozen.memory()),source,source+1,note,preview,entry,proposed,"PROPOSED",null);
      corrections.insert(proposal);outcome=new Outcome("PROPOSED",preview);
     }
    }
    case CONFIRM,REJECT -> {
     var p=corrections.find(work,decision.correctionId());
     if(p==null||!conversation.equals(p.conversationId())||!"PROPOSED".equals(p.state())||source<=p.reviewMessageIndex()
       ||p.reviewMessageIndex()>=messages.size()||!"assistant".equals(messages.get(p.reviewMessageIndex()).role())||!p.reviewText().equals(messages.get(p.reviewMessageIndex()).content()))throw conflict("只能回应本会话实际展示过的待确认纠正");
     if(decision.action()==MemoryTurnInterpreter.Action.REJECT){corrections.decide(work,p.id(),"REJECTED",source);outcome=new Outcome("REJECTED","已拒绝这条记忆纠正，现有记忆及正文保持原样。纠正记录已保留，可随时回查。");}
     else {
      var now=recall.freeze(work);
      if(p.chapterNote()){
       var chapter=now.library().find(p.chapterId());var version=chapter==null?null:chapter.find(p.version());
       var current=version==null?null:currentNote(now.library(),version);
       if(current==null||!p.sourceHash().equals(ChapterDigest.hash(version))
          ||!p.memoryHash().equals(MemoryCorrection.hash(current))){
        corrections.decide(work,p.id(),"STALE",source);
        outcome=new Outcome("STALE","采用版、创作依据或当前笔记已变化，提案已过期。请按最新原文重新提出纠正。");
       }else{
        notes.applyCorrection(version,p.afterNote());
        corrections.supersedeNote(p);
        corrections.decide(work,p.id(),"APPLIED",source);
        outcome=new Outcome("APPLIED","已按你的确认更新第 "+p.position()+" 章笔记。纠正前后与原文出处已留存，可在记忆纠正历史回查。");
       }
      }else if(p.chapterRevision()!=now.library().revision()||!p.memoryHash().equals(MemoryCorrection.hash(now.memory()))){
       corrections.decide(work,p.id(),"STALE",source);outcome=new Outcome("STALE","这条纠正的章节、创作依据或提取状态已变化，提案已标为过期，没有应用。请依据最新原文重新提出纠正。");
      }else{
       var v=now.library().find(p.chapterId()).find(p.version());
       if(!p.sourceHash().equals(ChapterDigest.hash(v))||!p.after().matches(v))throw conflict("纠正来源不匹配");
       tasks.invalidateStructuredFrom(work,p.position());tasks.applyCorrection(v,p.after());corrections.invalidateFrom(work,p.position(),p.id());corrections.decide(work,p.id(),"APPLIED",source);
       // Reaggregation is deterministic and performs no model calls.
       recall.freeze(work);
       outcome=new Outcome("APPLIED","已按你的确认纠正第 "+p.position()+" 章记忆，并依据有效记忆重建故事状态。原提取与本次纠正已留痕；下游旧摘要和结构化状态已标为过期，需明确重新提取。正文和采用版本保持原样。");
      }
     }
    }
    case REBUILD -> {var now=recall.freeze(work);outcome=new Outcome("REBUILT","已从当前有效的章节记忆重新聚合故事状态，没有调用提取模型。章节记忆状态："+now.memory().chapters().stream().map(e->"第"+e.position()+"章 "+e.state()).toList()+"。缺失或过期的记忆需指定章节重新提取。");}
    case HISTORY -> {var rows=history(work,0,10);outcome=new Outcome("HISTORY",rows.isEmpty()?"本作品还没有记忆纠正记录。":"最近的记忆纠正：\n"+String.join("\n",rows.stream().map(a->"- 第"+a.correction().position()+"章 v"+a.correction().version()+(a.correction().chapterNote()?" 章节笔记":" 旧摘要与结构化状态")+"："+a.correction().state()+"，当前生效="+a.effective()+"，记录 "+a.correction().id()).toList())+"\n可通过作品记忆纠正历史查看完整前后内容与原文出处。");}
    default -> throw conflict("不支持的记忆动作");
   }
   return finish.apply(outcome);
  }));
 }
 private static Document target(ChapterMemoryRecallService.Frozen f,Integer position){
  if(position==null)throw conflict("请指明要处理的章节");
  return f.library().chapters().stream().filter(d->d.position()==position&&d.acceptedVersion()!=null).findFirst().orElseThrow(()->conflict("没有这章的已采用正文"));
 }
 private static void validate(MemoryTurnInterpreter.Decision d,String note,MemoryCorrection open){
  if(d==null||d.action()==null||d.quote()==null||d.quote().isBlank()||d.quote().length()>2000||!note.contains(d.quote()))throw conflict("记忆动作缺少本轮作者原文依据");
  switch(d.action()){
   case PROPOSE,PROPOSE_NOTE,REEXTRACT -> {if(d.chapterPosition()==null||d.chapterPosition()<1||d.correctionId()!=null)throw conflict("请明确章节后再处理记忆");}
   case CONFIRM,REJECT -> {if(open==null||!open.id().equals(d.correctionId())||d.chapterPosition()!=null)throw conflict("没有本会话的待确认纠正");}
   default -> {if(d.chapterPosition()!=null||d.correctionId()!=null)throw conflict("记忆动作字段无效");}
  }
 }
 private static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
