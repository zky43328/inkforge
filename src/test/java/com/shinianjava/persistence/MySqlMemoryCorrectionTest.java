package com.shinianjava.persistence;
import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.memory.*;
import com.shinianjava.application.studio.*;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.conversation.service.WorkConversationService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.*;
import org.springframework.context.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.nio.file.Path;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static com.shinianjava.application.memory.MemoryTurnInterpreter.Action.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m4b_1225.*")
class MySqlMemoryCorrectionTest {
 @TempDir Path dir;
 final MySqlChapterMemoryTest fixture=new MySqlChapterMemoryTest();
 static final AtomicReference<MemoryTurnInterpreter.Action> action=new AtomicReference<>(PROPOSE);
 static final AtomicInteger position=new AtomicInteger(1);
 static final AtomicReference<java.util.function.UnaryOperator<ChapterDigest>> adjust=new AtomicReference<>(d->d);
 static final AtomicInteger proposals=new AtomicInteger();
 static final AtomicReference<MemoryCorrectionGenerator> proposalGenerator=new AtomicReference<>();
 static final AtomicReference<StudioIntentInterpreter.Route> routeChoice=new AtomicReference<>(StudioIntentInterpreter.Route.MEMORY);
 static final AtomicReference<Runnable> duringProposal=new AtomicReference<>(()->{});
 static final AtomicReference<Runnable> duringChapter=new AtomicReference<>(()->{});
 @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
 static class Fixed {
  @Bean @Primary com.shinianjava.application.chapter.ChapterModel fixedChapter(){return new com.shinianjava.application.chapter.ChapterModel(){
   public Decision interpret(Input input){return new Decision(Action.GENERATE,input.messages().get(input.messages().size()-1).content(),null,false,false,false,null);}
   public Draft generate(Input input,Decision decision,List<Version> preceding,Version base,int position){assertFalse(TransactionSynchronizationManager.isActualTransactionActive());duringChapter.get().run();return new Draft("送信","信使回来，城门完好。",new ModelInfo("fixed",1000,100,"fixed"),List.of());}
  };}
  @Bean @Primary StudioIntentInterpreter route(){return input->new StudioIntentInterpreter.Decision(routeChoice.get(),input.messages().get(input.messages().size()-1).content(),routeChoice.get()==StudioIntentInterpreter.Route.CHAT?"分类器文字不应直接展示":null);}
  @Bean @Primary MemoryTurnInterpreter judge(){return input->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());var a=action.get();return new MemoryTurnInterpreter.Decision(a,a==PROPOSE||a==PROPOSE_NOTE||a==REEXTRACT?position.get():null,a==CONFIRM||a==REJECT?(input.pending()==null?"unknown":input.pending().id()):null,input.messages().get(input.messages().size()-1).content());};}
  @Bean @Primary ChapterNoteGenerator noteFixture(){return new ChapterNoteGenerator(null){
   @Override public ChapterNote generate(Version source){return fixedNote(source,"旧笔记：信使已经归来。");}
   @Override public ChapterNote correct(Version source,ChapterNote before,String request){return fixedNote(source,request.startsWith("再次")?"补充：城门完好，信使未归。":"更正：信使尚未回来。");}
   private ChapterNote fixedNote(Version source,String text){
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    return new ChapterNote(text,List.of(new ChapterNote.Reference("E"+ChapterDigest.hash(source).substring(0,16)+":2",5,source.content().length())));
   }
  };}
  @Bean @Primary MemoryCorrectionGenerator proposal(){return new MemoryCorrectionGenerator(){
   public ChapterDigest generate(Version source,ChapterDigest old,List<com.shinianjava.memory.story.StoryIdentityCatalog.Identity> catalog,String note,KnowledgeTransitionContext prior)throws Exception{
    var delegate=proposalGenerator.get();if(delegate!=null){assertFalse(TransactionSynchronizationManager.isActualTransactionActive());proposals.incrementAndGet();return delegate.generate(source,old,catalog,note,prior);}return generate(source,old,catalog,note);
   }
   public ChapterDigest generate(Version source,ChapterDigest old,List<com.shinianjava.memory.story.StoryIdentityCatalog.Identity> catalog,String note){assertFalse(TransactionSynchronizationManager.isActualTransactionActive());proposals.incrementAndGet();duringProposal.get().run();
   var item=new ChapterDigest.Item(ChapterDigest.Kind.END_STATE,ChapterDigest.Frame.NARRATED,"城门完好，尚待信使归来",List.of(new ChapterDigest.Evidence(0,source.content().length(),source.content())));
   return adjust.get().apply(new ChapterDigest(source.workId(),source.chapterId(),source.version(),source.basis(),ChapterDigest.hash(source),ChapterDigest.PROTOCOL,"fixed-correction",List.of(item),old.story()));}};}
 }
 ConfigurableApplicationContext open(boolean web){return open(web,false);}
 ConfigurableApplicationContext open(boolean web,boolean notes){return new SpringApplicationBuilder(ShinianJavaApplication.class,MySqlChapterMemoryTest.Fixed.class,Fixed.class)
  .web(web?WebApplicationType.SERVLET:WebApplicationType.NONE).profiles("mysql").run("--server.port=0","--spring.main.banner-mode=off","--logging.level.root=WARN","--agent.memory.chapter.enabled=true","--agent.memory.chapter-note.enabled="+notes,"--agent.cases.enabled=false","--storage.snapshot-file="+dir.resolve("unused.json"));}
 @BeforeEach void reset(){fixture.dir=dir;fixture.reset();action.set(PROPOSE);routeChoice.set(StudioIntentInterpreter.Route.MEMORY);position.set(1);adjust.set(d->d);proposals.set(0);proposalGenerator.set(null);duringProposal.set(()->{});duringChapter.set(()->{});}
 MySqlChapterMemoryTest.Space prepared(ConfigurableApplicationContext app){var s=fixture.prepare(app);fixture.adopt(app,s,null);app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);return s;}
 MemoryCorrectionService.Outcome turn(ConfigurableApplicationContext app,MySqlChapterMemoryTest.Space s,MemoryTurnInterpreter.Action a,String text){return turn(app,s,a,text,false);}
 MemoryCorrectionService.Outcome turn(ConfigurableApplicationContext app,MySqlChapterMemoryTest.Space s,MemoryTurnInterpreter.Action a,String text,boolean rollback){
  action.set(a);var chats=app.getBean(WorkConversationService.class);chats.addUserMessage(s.work(),s.chat(),text);var messages=chats.getMessages(s.work(),s.chat());
  return app.getBean(MemoryCorrectionService.class).execute(s.work(),s.chat(),UUID.randomUUID().toString(),messages,ConversationMemory.window(messages),
   next->chats.commitIfMessagesUnchanged(s.work(),s.chat(),messages,messages.size()-1,next),
   result->{chats.addAssistantMessage(s.work(),s.chat(),messages.size(),result.text());if(rollback)throw new IllegalStateException("rollback");return result;});
 }
 @Test void proposalDoesNotApplyConfirmationInvalidatesDownstreamButNeverProse(){try(var app=open(false)){
  var s=prepared(app);fixture.adopt(app,s,null);app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);
  var chapters=app.getBean(ChapterStore.class);var before=chapters.read(s.work());var tasks=app.getBean(ChapterMemoryStore.class);var original=tasks.list(s.work());
  assertEquals("PROPOSED",turn(app,s,PROPOSE,"纠正第一章提取，信使未归也应写入摘要").code());assertEquals(original,tasks.list(s.work()));
  var service=app.getBean(MemoryCorrectionService.class);assertFalse(service.history(s.work(),0,10).get(0).effective());assertNotNull(service.pending(s.work(),s.chat()));
  assertEquals("APPLIED",turn(app,s,CONFIRM,"确认上面的记忆纠正").code());assertEquals(before,chapters.read(s.work()));assertEquals(1,proposals.get());
  var after=tasks.list(s.work());assertEquals("SUCCEEDED",after.get(0).state());assertTrue(after.get(0).digest().items().get(0).text().contains("信使"));assertEquals("STALE",after.get(1).state());
  assertTrue(service.history(s.work(),0,10).get(0).effective());assertEquals(original.get(0).digest(),service.history(s.work(),0,10).get(0).correction().before());
  assertEquals("REBUILT",turn(app,s,REBUILD,"重新聚合记忆").code());assertEquals(after,tasks.list(s.work()));assertEquals(2,MySqlChapterMemoryTest.calls.get());
  assertEquals("NOT_STARTED",app.getBean(ChapterMemoryService.class).process(s.work(),before.chapters().get(0).id(),1,"ordinary-retry",true).outcome());
  assertThrows(RuntimeException.class,()->turn(app,s,CONFIRM,"再确认"));
 }}
 @Test void rejectionAndOtherConversationCannotApply(){try(var app=open(false)){
  var s=prepared(app);var tasks=app.getBean(ChapterMemoryStore.class);var before=tasks.list(s.work());turn(app,s,PROPOSE,"纠正第一章摘要");
  var other=new MySqlChapterMemoryTest.Space(s.work(),app.getBean(WorkConversationService.class).create(s.work()).id());
  assertThrows(RuntimeException.class,()->turn(app,other,CONFIRM,"确认"));
  assertEquals("AWAITING_CONFIRMATION",turn(app,other,PROPOSE,"纠正第一章").code());assertEquals(1,proposals.get());
  assertEquals("REJECTED",turn(app,s,REJECT,"拒绝这条纠正").code());assertEquals(before,tasks.list(s.work()));
  var service=app.getBean(MemoryCorrectionService.class);var record=service.history(s.work(),0,10).get(0);assertEquals("REJECTED",record.correction().state());
  var foreign=fixture.prepare(app);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.get(foreign.work(),record.correction().id()));assertTrue(service.history(foreign.work(),0,10).isEmpty());assertThrows(RuntimeException.class,()->service.history(s.work(),0,21));
 }}
 @Test void changingSourceMakesPendingStaleAndHistoricalEffectiveFlagFalse(){try(var app=open(false)){
  var s=prepared(app);turn(app,s,PROPOSE,"纠正第一章摘要");var chapters=app.getBean(ChapterStore.class);var first=chapters.read(s.work()).chapters().get(0);
  fixture.adopt(app,s,first.id());assertEquals("STALE",turn(app,s,CONFIRM,"确认纠正").code());assertEquals("STALE",app.getBean(MemoryCorrectionService.class).history(s.work(),0,10).get(0).correction().state());
  app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);turn(app,s,PROPOSE,"纠正第一章摘要");turn(app,s,CONFIRM,"确认纠正");
  var service=app.getBean(MemoryCorrectionService.class);assertTrue(service.history(s.work(),0,1).get(0).effective());fixture.adopt(app,s,first.id());assertFalse(service.history(s.work(),0,1).get(0).effective());
 }}
 @Test void proposalAndConfirmationEffectsRollbackWithReply(){try(var app=open(false)){
  var s=prepared(app);assertThrows(IllegalStateException.class,()->turn(app,s,PROPOSE,"纠正第一章摘要",true));var service=app.getBean(MemoryCorrectionService.class);assertTrue(service.history(s.work(),0,10).isEmpty());
  turn(app,s,PROPOSE,"纠正第一章摘要");var before=app.getBean(ChapterMemoryStore.class).list(s.work());
  assertThrows(IllegalStateException.class,()->turn(app,s,CONFIRM,"确认纠正",true));assertNotNull(service.pending(s.work(),s.chat()));assertEquals(before,app.getBean(ChapterMemoryStore.class).list(s.work()));
  assertEquals("APPLIED",turn(app,s,CONFIRM,"确认纠正").code());
 }}
 @Test void chapterChangesDuringProposalRejectCandidate(){try(var app=open(false)){
  var s=prepared(app);var first=app.getBean(ChapterStore.class).read(s.work()).chapters().get(0);
  duringProposal.set(()->fixture.adopt(app,s,first.id()));assertThrows(RuntimeException.class,()->turn(app,s,PROPOSE,"纠正第一章摘要"));assertTrue(app.getBean(MemoryCorrectionService.class).history(s.work(),0,10).isEmpty());
 }}
 @Test void lateDownstreamExtractionCannotSurviveAuthorCorrection() throws Exception {try(var app=open(false)){
  var s=prepared(app);var second=fixture.adopt(app,s,null);var started=new CountDownLatch(1);var release=new CountDownLatch(1);
  MySqlChapterMemoryTest.during.set(()->{started.countDown();try{assertTrue(release.await(20,TimeUnit.SECONDS));}catch(InterruptedException e){throw new RuntimeException(e);}});
  var pool=Executors.newSingleThreadExecutor();try{
   var future=pool.submit(()->app.getBean(ChapterMemoryService.class).process(s.work(),second.chapterId(),1,"late",true));assertTrue(started.await(20,TimeUnit.SECONDS));
   turn(app,s,PROPOSE,"纠正第一章摘要");assertEquals("APPLIED",turn(app,s,CONFIRM,"确认纠正").code());release.countDown();assertEquals("STALE",future.get(20,TimeUnit.SECONDS).outcome());
   assertEquals("STALE",app.getBean(ChapterMemoryStore.class).list(s.work()).get(1).state());
  }finally{release.countDown();pool.shutdownNow();}
 }}
 @Test void staleDownstreamRequiresExplicitReextractionAndOldRetryCannotReplaceCorrection(){try(var app=open(false)){
  var s=prepared(app);fixture.adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);service.process(s.work(),null,0,null,false);
  turn(app,s,PROPOSE,"纠正第一章摘要");turn(app,s,CONFIRM,"确认纠正");int count=MySqlChapterMemoryTest.calls.get();service.processPending(s.work());assertEquals(count,MySqlChapterMemoryTest.calls.get());
  position.set(2);assertEquals("SUCCEEDED",turn(app,s,REEXTRACT,"明确重新提取第二章记忆").code());assertEquals(count+1,MySqlChapterMemoryTest.calls.get());
  position.set(1);assertEquals("NOT_STARTED",turn(app,s,REEXTRACT,"重新提取第一章记忆").code());assertTrue(app.getBean(MemoryCorrectionService.class).history(s.work(),0,1).get(0).effective());
 }}
 @Test void extractionStateChangeWithoutChapterRevisionAlsoExpiresProposal(){try(var app=open(false)){
  var s=prepared(app);var second=fixture.adopt(app,s,null);turn(app,s,PROPOSE,"纠正第一章摘要");
  app.getBean(ChapterMemoryService.class).process(s.work(),second.chapterId(),1,"other-extraction",true);
  assertEquals("STALE",turn(app,s,CONFIRM,"确认纠正").code());assertFalse(app.getBean(MemoryCorrectionService.class).history(s.work(),0,1).get(0).effective());
 }}
 @Test void correctionActuallyRebuildsStructuredFactsWithStableIdentity(){try(var app=open(false)){
  String id="12345678-1234-1234-1234-123456789abc";
  MySqlChapterMemoryTest.output.set(v->{var base=MySqlChapterMemoryTest.digest(v);var evidence=base.items().get(0).evidence();
   var person=new com.shinianjava.memory.story.StoryDelta.Character(id,"信使",List.of(),List.of(new ChapterDigest.Evidence(5,7,"信使")));
   var fact=new com.shinianjava.memory.story.StoryDelta.Fact(com.shinianjava.memory.story.StoryDelta.Kind.STATE,id,"城门状态",null,"破损",com.shinianjava.memory.story.StoryDelta.Frame.NARRATED,null,com.shinianjava.memory.story.StoryDelta.Time.CURRENT,null,evidence);
   return new ChapterDigest(base.workId(),base.chapterId(),base.version(),base.basis(),base.sourceHash(),base.protocol(),base.model(),base.items(),new com.shinianjava.memory.story.StoryDelta(List.of(person,new com.shinianjava.memory.story.StoryDelta.Character("87654321-1234-1234-1234-123456789abc","信使",List.of(),person.evidence())),List.of(fact)));});
  var s=prepared(app);var recall=app.getBean(ChapterMemoryRecallService.class);assertEquals("破损",recall.freeze(s.work()).story().current().get(0).fact().value());
  adjust.set(d->{var old=d.story().facts().get(0);var next=new com.shinianjava.memory.story.StoryDelta.Fact(old.kind(),old.subject(),old.predicate(),old.target(),"完好",old.frame(),old.holder(),old.time(),old.storyTime(),old.evidence());return new ChapterDigest(d.workId(),d.chapterId(),d.version(),d.basis(),d.sourceHash(),d.protocol(),d.model(),d.items(),new com.shinianjava.memory.story.StoryDelta(d.story().characters(),List.of(next)));});
  turn(app,s,PROPOSE,"纠正第一章记忆，原文城门是完好");assertEquals("破损",recall.freeze(s.work()).story().current().get(0).fact().value());turn(app,s,CONFIRM,"确认纠正");
  var projection=recall.freeze(s.work()).story();assertEquals("完好",projection.current().get(0).fact().value());assertEquals(id,projection.characters().get(0).id());
 }}
 @Test void generationUsingMemoryBeforeCorrectionCannotCommitAfterConfirmation(){try(var app=open(false)){
  var s=prepared(app);turn(app,s,PROPOSE,"纠正第一章摘要");var chapters=app.getBean(ChapterStore.class);var before=chapters.read(s.work());
  var chats=app.getBean(WorkConversationService.class);String writingChat=chats.create(s.work()).id();chats.addUserMessage(s.work(),writingChat,"续写下一章");
  duringChapter.set(()->assertEquals("APPLIED",turn(app,s,CONFIRM,"确认纠正").code()));
  assertThrows(com.shinianjava.application.publication.PublicationFailure.class,()->app.getBean(com.shinianjava.application.chapter.ChapterService.class).execute(s.work(),writingChat,new com.shinianjava.application.chapter.ChapterService.Command("memory-basis-changed",0,new Display(null,null,before.revision()))));
  assertEquals(before,chapters.read(s.work()));assertEquals(1,chats.getMessages(s.work(),writingChat).size());assertTrue(app.getBean(MemoryCorrectionService.class).history(s.work(),0,1).get(0).effective());
 }}
 @Test void httpReplayRestartAndHistoryKeepAuthorConfirmation() throws Exception {
  MySqlChapterMemoryTest.Space s;String id;String body;JsonMapper json=new JsonMapper();
  try(var app=open(true)){
   s=prepared(app);int port=((org.springframework.boot.web.server.context.WebServerApplicationContext)app).getWebServer().getPort();
   var client=HttpClient.newHttpClient();String url="http://127.0.0.1:"+port+"/works/"+s.work()+"/conversations/"+s.chat()+"/turns";
   body=json.writeValueAsString(new StudioTurnRequest("propose","纠正第一章摘要",1,1));var request=HttpRequest.newBuilder(URI.create(url)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
   var first=client.send(request,HttpResponse.BodyHandlers.ofString());assertEquals(200,first.statusCode());assertEquals("COMPLETED",json.readTree(first.body()).path("outcome").asText(),first.body());
   assertEquals(json.readTree(first.body()),json.readTree(client.send(request,HttpResponse.BodyHandlers.ofString()).body()));assertEquals(1,proposals.get());
   id=app.getBean(MemoryCorrectionService.class).pending(s.work(),s.chat()).id();
  }
  try(var app=open(true)){
   var service=app.getBean(MemoryCorrectionService.class);assertEquals(id,service.pending(s.work(),s.chat()).id());action.set(CONFIRM);
   int port=((org.springframework.boot.web.server.context.WebServerApplicationContext)app).getWebServer().getPort();String root="http://127.0.0.1:"+port+"/works/"+s.work();
   var client=HttpClient.newHttpClient();var request=HttpRequest.newBuilder(URI.create(root+"/conversations/"+s.chat()+"/turns")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(new StudioTurnRequest("confirm","确认这条记忆纠正",3,1)))).build();
   var result=client.send(request,HttpResponse.BodyHandlers.ofString());assertEquals(200,result.statusCode());assertEquals("COMPLETED",json.readTree(result.body()).path("outcome").asText(),result.body());assertEquals(json.readTree(result.body()),json.readTree(client.send(request,HttpResponse.BodyHandlers.ofString()).body()));
   var history=client.send(HttpRequest.newBuilder(URI.create(root+"/memory-corrections")).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(200,history.statusCode());assertTrue(json.readTree(history.body()).get(0).path("effective").asBoolean());assertEquals(1,proposals.get());assertEquals("APPLIED",service.get(s.work(),id).correction().state());
  }
  try(var app=open(false)){assertTrue(app.getBean(MemoryCorrectionService.class).get(s.work(),id).effective());assertNull(app.getBean(MemoryCorrectionService.class).pending(s.work(),s.chat()));assertEquals(5,app.getBean(WorkConversationService.class).getMessages(s.work(),s.chat()).size());}
 }
 @Test void chapterNoteCorrectionSurvivesRestartsAndIsIndependentOfStructuredCorrection() throws Exception {
  MySqlChapterMemoryTest.Space s;
  String noteId;
  String digestId;
  Library original;
  var client=HttpClient.newHttpClient();
  var json=new JsonMapper();
  try(var app=open(false,true)){
   s=prepared(app);
   var second=fixture.adopt(app,s,null);
   app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);
   original=app.getBean(ChapterStore.class).read(s.work());
   var first=original.chapters().get(0).find(1);
   var notes=app.getBean(ChapterNoteService.class);
   app.getBean(WorkCommitBoundary.class).inWork(s.work(),()->{notes.enqueue(first,1);notes.enqueue(second,2);return null;});
   notes.processPending(s.work(),first.chapterId(),1);
   notes.processPending(s.work(),second.chapterId(),1);
   var before=notes.inspect(s.work(),1).note();
   assertNotNull(before);
   assertEquals("PROPOSED",turn(app,s,PROPOSE_NOTE,"纠正第一章章节笔记，信使尚未回来").code());
   assertEquals(before,notes.inspect(s.work(),1).note());
   noteId=app.getBean(MemoryCorrectionService.class).pending(s.work(),s.chat()).id();
  }
  try(var app=open(true,true)){
   var corrections=app.getBean(MemoryCorrectionService.class);
   assertEquals(noteId,corrections.pending(s.work(),s.chat()).id());
   var notes=app.getBean(ChapterNoteService.class);
   var nextChapter=notes.inspect(s.work(),2).note();
   assertNotNull(nextChapter);
   var digests=app.getBean(ChapterMemoryStore.class);
   var before=digests.list(s.work());
   action.set(CONFIRM);
   int port=((org.springframework.boot.web.server.context.WebServerApplicationContext)app).getWebServer().getPort();
   int messageCount=app.getBean(WorkConversationService.class).getMessages(s.work(),s.chat()).size();
   var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/works/"+s.work()+"/conversations/"+s.chat()+"/turns"))
    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
      new StudioTurnRequest("confirm-note","确认这条章节笔记纠正",messageCount,1)))).build();
   var confirmation=client.send(request,HttpResponse.BodyHandlers.ofString());
   assertEquals(200,confirmation.statusCode());
   assertEquals("COMPLETED",json.readTree(confirmation.body()).path("outcome").asText(),confirmation.body());
   assertEquals(json.readTree(confirmation.body()),json.readTree(client.send(request,HttpResponse.BodyHandlers.ofString()).body()));
   assertEquals(before,digests.list(s.work()));
   assertTrue(corrections.get(s.work(),noteId).effective());
   assertEquals("PROPOSED",turn(app,s,PROPOSE,"纠正第一章结构化记忆").code());
   digestId=corrections.pending(s.work(),s.chat()).id();
   assertEquals("APPLIED",turn(app,s,CONFIRM,"确认结构化纠正").code());
   assertEquals("更正：信使尚未回来。",notes.inspect(s.work(),1).note().note());
   assertEquals(nextChapter,notes.inspect(s.work(),2).note());
   assertEquals("STALE",digests.list(s.work()).get(1).state());
  }
  try(var app=open(false,true)){
   var corrections=app.getBean(MemoryCorrectionService.class);
   var chapters=app.getBean(ChapterStore.class);
   var notes=app.getBean(ChapterNoteService.class);
   var audit=corrections.get(s.work(),noteId);
   assertTrue(audit.effective());
   assertTrue(corrections.get(s.work(),digestId).effective());
   assertEquals(original,chapters.read(s.work()));
   assertEquals(audit.correction().afterNote(),notes.inspect(s.work(),1).note());
   assertEquals("旧笔记：信使已经归来。",audit.correction().beforeNote().note());
   assertNull(corrections.pending(s.work(),s.chat()));
   assertEquals("PROPOSED",turn(app,s,PROPOSE_NOTE,"再次纠正第一章章节笔记").code());
   var secondNoteId=corrections.pending(s.work(),s.chat()).id();
   assertEquals("APPLIED",turn(app,s,CONFIRM,"确认再次纠正章节笔记").code());
   assertTrue(corrections.get(s.work(),digestId).effective());
   assertEquals("STALE",corrections.get(s.work(),noteId).correction().state());
   assertTrue(corrections.get(s.work(),secondNoteId).effective());
   assertEquals("PROPOSED",turn(app,s,PROPOSE_NOTE,"第三次纠正第一章章节笔记").code());
   fixture.adopt(app,s,original.chapters().get(0).id());
   assertEquals("STALE",turn(app,s,CONFIRM,"确认这条章节笔记纠正").code());
   assertFalse(corrections.get(s.work(),secondNoteId).effective());
   assertFalse(corrections.get(s.work(),digestId).effective());
  }
 }

}
