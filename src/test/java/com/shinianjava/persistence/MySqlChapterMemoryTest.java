package com.shinianjava.persistence;
import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.memory.*;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.application.publication.PlatformProfileCatalog;
import com.shinianjava.agent.context.WritingContextAssembler;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.llm.ModelClient;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.*;
import org.springframework.context.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m(?:[234]|4b)_1225.*")
class MySqlChapterMemoryTest {
 @TempDir Path dir;
 static final AtomicInteger calls=new AtomicInteger();
 static final AtomicReference<java.util.function.Function<Version,ChapterDigest>> output=new AtomicReference<>(MySqlChapterMemoryTest::digest);
 static final AtomicReference<java.util.List<com.shinianjava.memory.story.StoryIdentityCatalog.Identity>> seenCatalog=new AtomicReference<>(List.of());
 static final AtomicReference<KnowledgeTransitionContext> seenPrior=new AtomicReference<>();
 static final AtomicBoolean fail=new AtomicBoolean();
 static final AtomicReference<Runnable> during=new AtomicReference<>(()->{});
 @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
 static class Fixed {
  @Bean @Primary ModelClient noPaidCalls(){return mock(ModelClient.class, invocation->{throw new AssertionError("Unexpected model call");});}
  @Bean @Primary ChapterDigestGenerator fixedDigest(){return new ChapterDigestGenerator(){
   public ChapterDigest generate(Version source){
   assertFalse(TransactionSynchronizationManager.isActualTransactionActive());calls.incrementAndGet();during.get().run();
   if(fail.get())throw new IllegalStateException("fixed failure");
   return output.get().apply(source);
   }
   public ChapterDigest generate(Version source,List<com.shinianjava.memory.story.StoryIdentityCatalog.Identity> catalog){seenCatalog.set(catalog);return generate(source);}
   public ChapterDigest generate(Version source,List<com.shinianjava.memory.story.StoryIdentityCatalog.Identity> catalog,KnowledgeTransitionContext prior){seenPrior.set(prior);return generate(source,catalog);}
  };}
 }
 static ChapterDigest digest(Version source){
  var e=new ChapterDigest.Evidence(0,4,source.content().substring(0,4));
  var item=new ChapterDigest.Item(ChapterDigest.Kind.END_STATE,ChapterDigest.Frame.NARRATED,"城门完好",List.of(e));
  return new ChapterDigest(source.workId(),source.chapterId(),source.version(),source.basis(),ChapterDigest.hash(source),ChapterDigest.PROTOCOL,"fixed",List.of(item),new com.shinianjava.memory.story.StoryDelta(List.of(),List.of()));
 }
 ConfigurableApplicationContext open(){return open(true);}
 ConfigurableApplicationContext open(boolean enabled){return new SpringApplicationBuilder(ShinianJavaApplication.class,Fixed.class).web(WebApplicationType.NONE).profiles("mysql").run(
  "--spring.main.banner-mode=off","--logging.level.root=WARN","--agent.memory.chapter.enabled="+enabled,"--storage.snapshot-file="+dir.resolve("unused.json"));}
 record Space(String work,String chat){}
 Space prepare(ConfigurableApplicationContext app){try{
  String work=app.getBean(WorkService.class).create("章节记忆虚构验收").id();var chats=app.getBean(WorkConversationService.class);
  String chat=chats.create(work).id();chats.addUserMessage(work,chat,"测试故事：守城，次日送信。");
  var outlines=app.getBean(OutlineVersionService.class);
  chats.commitIfMessagesUnchanged(work,chat,chats.getMessages(work,chat),0,()->outlines.createPending(work,"第一章守城，第二章送信，第三章归来。",0));outlines.accept(work,1);
  var skill=loadBinding(app);

  app.getBean(WritingSnapshotService.class).selectPlatformIfUnchanged(work,outlines.getHistory(work),0,
   new PlatformSelection(work,1,"zhihu_yanxuan","zhihu_yanxuan",skill,1,0,new PlatformSelection.Source("OPTION",chat,null,"memory-fixture")));
  return new Space(work,chat);
 }catch(Exception e){throw new IllegalStateException(e);}}
 com.shinianjava.writing.platform.PlatformSelection.SkillBinding loadBinding(ConfigurableApplicationContext app) {
  try{return WritingContextAssembler.binding(app.getBean(PlatformProfileCatalog.class).load("zhihu_yanxuan"));}catch(Exception e){throw new IllegalStateException(e);}
 }
 Version append(ConfigurableApplicationContext app,Space s,String chapter){
  var store=app.getBean(ChapterStore.class);var lib=store.read(s.work());var refs=new ArrayList<Ref>();
  for(var d:lib.chapters()){if(d.id().equals(chapter))break;if(d.acceptedVersion()!=null)refs.add(new Ref(d.id(),d.acceptedVersion()));}
  return store.append(s.work(),lib,chapter,s.chat(),0,chapter==null?"GENERATE":"REVISE","城门","城门完好。信使尚未回来。",new Basis(1,0,1,refs),null,null,List.of());
 }
 Version adopt(ConfigurableApplicationContext app,Space s,String chapter){
  var v=append(app,s,chapter);var store=app.getBean(ChapterStore.class);store.adopt(s.work(),store.read(s.work()),v.chapterId(),v.version());return v;
 }
 @BeforeEach void reset(){calls.set(0);fail.set(false);during.set(()->{});output.set(MySqlChapterMemoryTest::digest);seenCatalog.set(List.of());seenPrior.set(null);}
 @Test void adoptionRegistersAtomicallyAndPendingDoesNotPollute(){try(var app=open()){
  var s=prepare(app);var store=app.getBean(ChapterStore.class);var tasks=app.getBean(ChapterMemoryStore.class);var service=app.getBean(ChapterMemoryService.class);
  var v=append(app,s,null);assertTrue(tasks.list(s.work()).isEmpty());
  assertThrows(IllegalStateException.class,()->app.getBean(WorkCommitBoundary.class).inWork(s.work(),()->{
   store.adopt(s.work(),store.read(s.work()),v.chapterId(),v.version());throw new IllegalStateException("rollback");}));
  assertNull(store.read(s.work()).find(v.chapterId()).acceptedVersion());assertTrue(tasks.list(s.work()).isEmpty());
  store.adopt(s.work(),store.read(s.work()),v.chapterId(),1);assertEquals("PENDING",tasks.list(s.work()).get(0).state());
  assertEquals("SUCCEEDED",service.process(s.work(),null,0,null,false).outcome());assertEquals(1,calls.get());
  append(app,s,v.chapterId());assertNotNull(service.read(s.work()).find(v.chapterId(),1));assertEquals(1,store.read(s.work()).find(v.chapterId()).acceptedVersion());
  assertEquals("NOT_STARTED",service.process(s.work(),null,0,null,false).outcome());assertEquals(1,calls.get());
 }}
 @Test void failureDoesNotUndoAdoptionAndEveryRetryIdRemainsConsumed(){try(var app=open()){
  var s=prepare(app);var v=adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);fail.set(true);
  assertEquals("FAILED",service.process(s.work(),null,0,null,false).outcome());
  assertEquals(1,app.getBean(ChapterStore.class).read(s.work()).find(v.chapterId()).acceptedVersion());
  service.processPending(s.work());assertEquals(1,calls.get());
  service.process(s.work(),v.chapterId(),1,"retry-a",true);service.process(s.work(),v.chapterId(),1,"retry-b",true);
  assertEquals(3,calls.get());fail.set(false);
  assertFalse(service.process(s.work(),v.chapterId(),1,"retry-a",true).started());assertEquals(3,calls.get());
  assertEquals("SUCCEEDED",service.process(s.work(),v.chapterId(),1,"retry-c",true).outcome());assertEquals(4,calls.get());
  assertFalse(service.process(s.work(),v.chapterId(),1,"retry-c",true).started());
  assertThrows(RuntimeException.class,()->service.process(s.work(),v.chapterId(),1,"bad id",true));
 }}
 @Test void reAdoptionInvalidatesEarlierAndDownstreamButKeepsProseAndHistory(){try(var app=open()){
  var s=prepare(app);var first=adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);
  service.process(s.work(),null,0,null,false);var second=adopt(app,s,null);service.process(s.work(),null,0,null,false);
  assertNotNull(service.read(s.work()).find(second.chapterId(),1));var replacement=adopt(app,s,first.chapterId());
  var view=service.read(s.work());assertNull(view.find(first.chapterId(),1));assertNull(view.find(second.chapterId(),1));
  var all=app.getBean(ChapterMemoryStore.class).list(s.work());assertEquals(3,all.size());
  assertEquals(2,all.stream().filter(t->t.state().equals("STALE")&&t.digest()!=null).count());
  assertEquals(second.content(),app.getBean(ChapterStore.class).read(s.work()).find(second.chapterId()).find(1).content());
  assertEquals("SUCCEEDED",service.process(s.work(),replacement.chapterId(),replacement.version(),null,false).outcome());
 }}
 @Test void sourceChangedDuringExtractionDiscardsLateResult(){try(var app=open()){
  var s=prepare(app);var v=adopt(app,s,null);during.set(()->adopt(app,s,v.chapterId()));
  assertEquals("STALE",app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false).outcome());
  var old=app.getBean(ChapterMemoryStore.class).list(s.work()).get(0);assertEquals("STALE",old.state());assertNull(old.digest());
 }}
 @Test void formalBasisChangeRejectsSummaryWithoutChangingOriginal(){try(var app=open()){
  var s=prepare(app);var v=adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);service.process(s.work(),null,0,null,false);
  var chats=app.getBean(WorkConversationService.class);var outlines=app.getBean(OutlineVersionService.class);
  chats.commitIfMessagesUnchanged(s.work(),s.chat(),chats.getMessages(s.work(),s.chat()),0,()->outlines.createPending(s.work(),"新大纲",0));outlines.accept(s.work(),2);
  assertEquals("STALE",service.read(s.work()).chapters().get(0).state());assertFalse(service.process(s.work(),v.chapterId(),1,"new",true).started());
  assertEquals(1,calls.get());assertEquals(v.content(),app.getBean(ChapterStore.class).read(s.work()).find(v.chapterId()).find(1).content());
 }}
 @Test void concurrentClaimOnlyOneAndCrossWorkIsEmpty() throws Exception {try(var app=open()){
  var s=prepare(app);var v=adopt(app,s,null);var tasks=app.getBean(ChapterMemoryStore.class);var commits=app.getBean(WorkCommitBoundary.class);
  var pool=Executors.newFixedThreadPool(2);
  try{var a=pool.submit(()->commits.inWork(s.work(),()->tasks.claim(s.work(),v.chapterId(),1,"a",false)));
   var b=pool.submit(()->commits.inWork(s.work(),()->tasks.claim(s.work(),v.chapterId(),1,"b",false)));
   assertEquals(1,(a.get()!=null?1:0)+(b.get()!=null?1:0));
  }finally{pool.shutdownNow();}
  var other=prepare(app);assertTrue(app.getBean(ChapterMemoryService.class).read(other.work()).chapters().isEmpty());
  assertFalse(app.getBean(ChapterMemoryService.class).process(other.work(),v.chapterId(),1,"cross",true).started());assertEquals(0,calls.get());
 }}
 @Test void restartRetainsSucceededPendingAndInterruptsRunningWithoutCallingModel(){
  Space s;Version first,second,third;
  try(var app=open()){
   s=prepare(app);first=adopt(app,s,null);app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);
   second=adopt(app,s,null);third=adopt(app,s,null);
   app.getBean(WorkCommitBoundary.class).inWork(s.work(),()->app.getBean(ChapterMemoryStore.class).claim(s.work(),second.chapterId(),1,"interrupted",false));
  }
  try(var app=open()){
   var service=app.getBean(ChapterMemoryService.class);var view=service.read(s.work());assertNotNull(view.find(first.chapterId(),1));
   assertEquals("FAILED",view.chapters().get(1).state());assertEquals("INTERRUPTED",view.chapters().get(1).failureCode());
   assertEquals("PENDING",view.chapters().get(2).state());assertEquals(1,calls.get());
   assertFalse(service.process(s.work(),second.chapterId(),1,"interrupted",true).started());
   assertFalse(service.process(s.work(),third.chapterId(),1,null,false).started());
   assertEquals("SUCCEEDED",service.process(s.work(),second.chapterId(),1,"restart-explicit",true).outcome());
   assertEquals("SUCCEEDED",service.process(s.work(),third.chapterId(),1,null,false).outcome());assertEquals(3,calls.get());
  }
 }
 @Test void lateAttemptCannotOverwriteNewOwnerAndMissingLegacyJobBackfills(){try(var app=open()){
  var s=prepare(app);var v=adopt(app,s,null);var tasks=app.getBean(ChapterMemoryStore.class);var commits=app.getBean(WorkCommitBoundary.class);
  var old=commits.inWork(s.work(),()->tasks.claim(s.work(),v.chapterId(),1,"old",false));
  commits.inWork(s.work(),()->{tasks.finish(old,"FAILED",null,"EXTRACTION_FAILED");return null;});
  var current=commits.inWork(s.work(),()->tasks.claim(s.work(),v.chapterId(),1,"new",true));
  commits.inWork(s.work(),()->{tasks.finish(old,"SUCCEEDED",digest(v),null);return null;});
  assertEquals("RUNNING",tasks.list(s.work()).get(0).state());assertEquals(current.token(),tasks.list(s.work()).get(0).token());
  commits.inWork(s.work(),()->{tasks.finish(current,"SUCCEEDED",digest(v),null);return null;});
  assertNotNull(app.getBean(ChapterMemoryService.class).read(s.work()).find(v.chapterId(),1));
  var legacy=prepare(app);var source=adopt(app,legacy,null);
  var jdbc=new org.springframework.jdbc.core.JdbcTemplate(app.getBean(javax.sql.DataSource.class));
  jdbc.update("DELETE FROM chapter_memory_tasks WHERE work_id=?",legacy.work());
  assertTrue(tasks.list(legacy.work()).isEmpty());
  assertEquals("PENDING",app.getBean(ChapterMemoryService.class).read(legacy.work()).chapters().get(0).state());
  assertEquals(0,calls.get());assertEquals(source.version(),tasks.list(legacy.work()).get(0).version());
 }}
 @Test void disabledStillRegistersAndBackfillsButNeverCallsGenerator(){try(var app=open(false)){
  var s=prepare(app);var v=adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);
  service.processPending(s.work());assertEquals("DISABLED",service.process(s.work(),v.chapterId(),1,"retry",true).outcome());assertEquals(0,calls.get());
  assertEquals("PENDING",service.read(s.work()).chapters().get(0).state());
 }}
}
