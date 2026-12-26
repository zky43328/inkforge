package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
import com.shinianjava.memory.story.*;

@Service @Profile("mysql")
public final class ChapterMemoryService {
 private final ChapterStore chapters;private final ChapterMemoryStore tasks;private final WorkCommitBoundary commits;
 private final WorkRequirementService requirements;private final WritingSnapshotService snapshots;private final ChapterDigestGenerator generator;
 private final boolean enabled;
 public ChapterMemoryService(ChapterStore chapters,ChapterMemoryStore tasks,WorkCommitBoundary commits,
   WorkRequirementService requirements,WritingSnapshotService snapshots,ChapterDigestGenerator generator,
   @Value("${agent.memory.chapter.enabled:false}") boolean enabled){
  this.chapters=chapters;this.tasks=tasks;this.commits=commits;this.requirements=requirements;this.snapshots=snapshots;this.generator=generator;this.enabled=enabled;
 }
 public record Result(boolean started,String outcome,ChapterDigestView memory){}
 private record Claim(ChapterMemoryTask task,Version source,List<StoryIdentityCatalog.Identity> catalog,KnowledgeTransitionContext prior){}
 /** No model call: also registers current adopted versions that predate V008. */
 public ChapterDigestView read(String work){return commits.inWork(work,()->view(work,chapters.read(work)));}
 public ChapterDigestView read(String work,Library frozen){return commits.inWork(work,()->{chapters.requireRevision(work,frozen.revision());return view(work,frozen);});}
 public StoryProjection story(String work){return commits.inWork(work,()->{
  var library=chapters.read(work);var history=view(work,library);
  var adopted=library.chapters().stream().map(d->d.find(d.acceptedVersion())).filter(Objects::nonNull).toList();
  return StoryProjection.build(work,library.revision(),adopted,history);
 });}
 /** Pure inspection for dialogue: unlike read(), never registers extraction tasks or calls a model. */
 public ChapterDigestView inspect(String work,Library frozen){return commits.inWork(work,()->{
  chapters.requireRevision(work,frozen.revision());return view(work,frozen,false);
 });}
 private ChapterDigestView view(String work,Library library){
  return view(work,library,true);
 }
 private ChapterDigestView view(String work,Library library,boolean register){
  var available=new ArrayList<ChapterDigestView.Entry>();
  for(var doc:library.chapters()) {
   if(!work.equals(doc.workId()))throw new IllegalArgumentException("章节记忆不得跨作品");
   var source=doc.find(doc.acceptedVersion());if(source==null)continue;
   boolean current=current(work,library,source);
   if(current&&register)tasks.enqueue(source,doc.position());
   var task=find(work,doc.id(),source.version());
   boolean valid=task!=null&&task.sourceHash().equals(ChapterDigest.hash(source));
   var digest=current&&valid&&"SUCCEEDED".equals(task.state())&&task.digest()!=null&&task.digest().matches(source)?task.digest():null;
   String state=!current?"STALE":task==null?"NOT_EXTRACTED":!valid?"STALE":task.state();
   if("SUCCEEDED".equals(state)&&digest==null)state="INVALID";
   var legacy=current?tasks.list(work).stream().filter(t->work.equals(t.workId())&&doc.id().equals(t.chapterId())&&source.version()==t.version()
    &&ChapterDigest.LEGACY_PROTOCOL.equals(t.protocol())&&"SUCCEEDED".equals(t.state())&&t.digest()!=null
    &&t.sourceHash().equals(ChapterDigest.hash(source))&&t.digest().matches(source)).map(ChapterMemoryTask::digest).findFirst().orElse(null):null;
   available.add(new ChapterDigestView.Entry(new Ref(doc.id(),source.version()),doc.position(),state,task==null?0:task.attempts(),task==null?null:task.failureCode(),digest,legacy));
  }
  return new ChapterDigestView(work,library.revision(),available);
 }
 /** Called only outside the chapter-operation transaction; no retry of FAILED jobs. */
 public void processPending(String work){
  if(!enabled)return;
  try {process(work,null,0,null,false);}catch(RuntimeException failedPreparation){
   org.slf4j.LoggerFactory.getLogger(ChapterMemoryService.class).warn("章节记忆处理未完成，请查看该作品的记忆任务状态；稿件采用不受影响");
  }
 }
 public Result process(String work,String chapter,int version,String operationId,boolean retry){
  if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("章节记忆模型不能在事务中调用");
  if(retry&&(operationId==null||!operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")))throw conflict("重试操作编号无效");
  if(!enabled)return new Result(false,"DISABLED",read(work));
  var claim=commits.inWork(work,()->{
   var library=chapters.read(work);view(work,library);
   for(var candidate:tasks.list(work)) {
    if(!work.equals(candidate.workId())||!ChapterDigest.PROTOCOL.equals(candidate.protocol()))continue;
    if(chapter!=null&&(!chapter.equals(candidate.chapterId())||version!=candidate.version()))continue;
    var doc=library.find(candidate.chapterId());var source=doc==null?null:doc.find(candidate.version());
    if(source==null||!current(work,library,source)||!candidate.sourceHash().equals(ChapterDigest.hash(source)))continue;
    boolean earlierReady=library.chapters().stream().filter(d->d.position()<doc.position()).allMatch(d->{
     var previous=d.find(d.acceptedVersion());var ready=previous==null?null:find(work,d.id(),previous.version());
     return ready!=null&&"SUCCEEDED".equals(ready.state())&&ready.digest()!=null&&ready.digest().story()!=null&&ready.digest().matches(previous);
    });
    if(!earlierReady)continue;
    var catalog=StoryIdentityCatalog.forSource(work,source,library,tasks.list(work));
    var prior=KnowledgeTransitionContext.before(source,library,view(work,library,false));
    var task=tasks.claim(work,candidate.chapterId(),candidate.version(),retry?operationId:"auto:"+candidate.sourceHash(),retry);
    if(task!=null)return new Claim(task,source,catalog,prior);
   }
   return null;
  });
  if(claim==null)return new Result(false,"NOT_STARTED",read(work));
  String outcome;
  try {
   var digest=generator.generate(claim.source(),claim.catalog(),claim.prior());
   claim.prior().validate(claim.source(),digest);
   if(digest==null||digest.story()==null||!ChapterDigest.PROTOCOL.equals(digest.protocol())||!digest.matches(claim.source())||new tools.jackson.databind.ObjectMapper().writeValueAsBytes(digest).length>ChapterDigest.MAX_BYTES)
    throw new IllegalArgumentException("章节记忆结果来源或预算错误");
   outcome=commits.inWork(work,()->{
    var currentLibrary=chapters.read(work);
    if(!current(work,currentLibrary,claim.source())){tasks.finish(claim.task(),"STALE",null,"SOURCE_CHANGED");return "STALE";}
    var active=find(work,claim.task().chapterId(),claim.task().version());
    if(active==null||!"RUNNING".equals(active.state())||!Objects.equals(active.token(),claim.task().token()))return "STALE";
    if(!claim.prior().equals(KnowledgeTransitionContext.before(claim.source(),currentLibrary,view(work,currentLibrary,false)))){tasks.finish(claim.task(),"STALE",null,"SOURCE_CHANGED");return "STALE";}
    tasks.finish(claim.task(),"SUCCEEDED",digest,null);return "SUCCEEDED";
   });
  }catch(Exception failure){
   if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
   String code=failure instanceof InterruptedException?"INTERRUPTED":failure instanceof com.shinianjava.llm.ModelCallException m?m.failureCode().name():"EXTRACTION_FAILED";
   outcome=commits.inWork(work,()->{
    var active=find(work,claim.task().chapterId(),claim.task().version());
    if(active==null||!"RUNNING".equals(active.state())||!Objects.equals(active.token(),claim.task().token()))return "STALE";
    boolean valid=current(work,chapters.read(work),claim.source());
    tasks.finish(claim.task(),valid?"FAILED":"STALE",null,valid?code:"SOURCE_CHANGED");return valid?"FAILED":"STALE";
   });
  }
  return new Result(true,outcome,read(work));
 }
 private ChapterMemoryTask find(String work,String chapter,int version){return tasks.list(work).stream().filter(t->work.equals(t.workId())&&chapter.equals(t.chapterId())&&version==t.version()&&ChapterDigest.PROTOCOL.equals(t.protocol())).findFirst().orElse(null);}
 boolean current(String work,Library library,Version source){
  if(!work.equals(source.workId()))return false;
  var outline=snapshots.getCurrentAcceptedOutline(work);var platform=snapshots.getCurrentPlatformSelection(work);
  if(outline==null||platform==null)return false;long requirement=requirements.getSnapshot(work).version();
  var refs=new ArrayList<Ref>();
  for(var doc:library.chapters()) {
   if(!work.equals(doc.workId()))return false;
   var accepted=doc.find(doc.acceptedVersion());if(accepted==null)return false;
   var expected=new Basis(outline.version(),requirement,platform.revision(),refs);
   if(!expected.equals(accepted.basis()))return false;
   if(doc.id().equals(source.chapterId()))return accepted.version()==source.version()&&ChapterDigest.hash(accepted).equals(ChapterDigest.hash(source));
   refs.add(new Ref(doc.id(),accepted.version()));
  }
  return false;
 }
 private ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
