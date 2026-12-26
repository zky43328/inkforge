package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.memory.*;
import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.DialogueAgent;
import com.shinianjava.agent.harness.DiscussionTask;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.agent.tool.memory.*;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.llm.*;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.nio.file.Path;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m4b?_1225.*")
class MySqlMemoryRecallTest {
 @TempDir Path dir;
 final MySqlChapterMemoryTest fixture=new MySqlChapterMemoryTest();
 final JsonMapper json=new JsonMapper();
 @BeforeEach void setup(){fixture.dir=dir;fixture.reset();}
 @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
 static class Routes {
  @Bean @Primary StudioIntentInterpreter memoryChatRoute(){return input->{var last=input.messages().get(input.messages().size()-1).content();
   return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT,last,"只读回查");};}
 }
 DialogueContext context(org.springframework.context.ConfigurableApplicationContext app,MySqlChapterMemoryTest.Space s){
  var chats=app.getBean(WorkConversationService.class);
  return new DialogueContext(app.getBean(WorkService.class).getById(s.work()),s.chat(),app.getBean(WorkRequirementService.class).getSnapshot(s.work()),
   app.getBean(OutlineVersionService.class).freezeReview(s.work()),chats.getMessages(s.work(),s.chat()));
 }
 String source(Version v){return json.writeValueAsString(Map.of("chapterId",v.chapterId(),"version",v.version(),"start",0,"length",100));}
 @Test void inspectIsPureAndDoesNotRequeueMissingTasksOrExtract(){try(var app=fixture.open()){
  var s=fixture.prepare(app);var v=fixture.adopt(app,s,null);var chapters=app.getBean(ChapterStore.class);var before=chapters.read(s.work());
  var jdbc=new org.springframework.jdbc.core.JdbcTemplate(app.getBean(javax.sql.DataSource.class));
  jdbc.update("DELETE FROM chapter_memory_tasks WHERE work_id=?",s.work());
  var service=app.getBean(ChapterMemoryRecallService.class);var frozen=service.freeze(s.work());
  assertEquals("PARTIAL",frozen.story().availability());assertEquals("NOT_EXTRACTED",frozen.memory().chapters().get(0).state());
  assertEquals("CURRENT_ADOPTED",json.readTree(new ChapterSourceTool(service).bind(context(app,s)).execute(source(v)).content()).path("sourceState").asText());
  service.requireUnchanged(frozen);assertTrue(app.getBean(ChapterMemoryStore.class).list(s.work()).isEmpty());
  assertEquals(before,chapters.read(s.work()));assertEquals(0,MySqlChapterMemoryTest.calls.get());
 }}
 @Test void pendingHistoryAndOtherWorkRemainDistinct(){try(var app=fixture.open()){
  var s=fixture.prepare(app);var v1=fixture.adopt(app,s,null);var service=app.getBean(ChapterMemoryRecallService.class);
  var pending=fixture.append(app,s,v1.chapterId());var tool=new ChapterSourceTool(service).bind(context(app,s));
  assertEquals("CURRENT_ADOPTED",json.readTree(tool.execute(source(v1)).content()).path("sourceState").asText());
  assertEquals("PENDING_REVIEW",json.readTree(tool.execute(source(pending)).content()).path("sourceState").asText());
  var store=app.getBean(ChapterStore.class);store.adopt(s.work(),store.read(s.work()),pending.chapterId(),pending.version());
  var updated=new ChapterSourceTool(service).bind(context(app,s));assertEquals("HISTORICAL",json.readTree(updated.execute(source(v1)).content()).path("sourceState").asText());
  assertFalse(json.readTree(updated.execute(source(v1)).content()).path("currentStorySource").asBoolean());
  var other=fixture.prepare(app);assertEquals("NOT_FOUND",new ChapterSourceTool(service).bind(context(app,other)).execute(source(v1)).status());
  assertEquals(0,MySqlChapterMemoryTest.calls.get());
 }}
 @Test void changedFormalBasisAndChangedMemoryTasksInvalidateTheFrozenRead(){try(var app=fixture.open()){
  var s=fixture.prepare(app);var v=fixture.adopt(app,s,null);var service=app.getBean(ChapterMemoryRecallService.class);var frozen=service.freeze(s.work());
  app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.requireUnchanged(frozen));
  var current=service.freeze(s.work());var chats=app.getBean(WorkConversationService.class);var outlines=app.getBean(OutlineVersionService.class);
  chats.commitIfMessagesUnchanged(s.work(),s.chat(),chats.getMessages(s.work(),s.chat()),0,()->outlines.createPending(s.work(),"新的守城大纲",0));outlines.accept(s.work(),2);
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.requireUnchanged(current));
  var n=json.readTree(new ChapterSourceTool(service).bind(context(app,s)).execute(source(v)).content());
  assertEquals("STALE_ADOPTED",n.path("sourceState").asText());assertFalse(n.path("currentStorySource").asBoolean());
  assertEquals("PARTIAL",service.freeze(s.work()).story().availability());
 }}
 @Test void restartPreservesSameRecallWithoutAdditionalExtraction(){
  MySqlChapterMemoryTest.Space s;ChapterMemoryRecallService.Frozen before;
  try(var app=fixture.open()){
   s=fixture.prepare(app);fixture.adopt(app,s,null);app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);
   before=app.getBean(ChapterMemoryRecallService.class).freeze(s.work());
  }
  try(var app=fixture.open()){
   var recall=app.getBean(ChapterMemoryRecallService.class);assertEquals(before,recall.freeze(s.work()));recall.requireUnchanged(before);
   assertEquals(1,MySqlChapterMemoryTest.calls.get());
  }
 }
 @Test void chapterChangeAfterModelReplyButBeforeCommitIsStillRejected() throws Exception {try(var app=fixture.open()){
  var s=fixture.prepare(app);var v=fixture.adopt(app,s,null);var model=app.getBean(ModelClient.class);
  doReturn(true).when(model).supportsToolCalling();doReturn("fixed").when(model).modelName();doReturn("fixed-tools").when(model).toolProtocol();
  doReturn(new ToolModelCompletion(ToolMessage.assistant("已回看第一章，尚未改稿。"),"stop"))
   .when(model).completeWithTools(anyString(),anyList(),anyList(),anyInt(),anyLong());
  var dialogue=app.getBean(DialogueAgent.class);var reply=dialogue.respond(context(app,s),DiscussionTask.OUTLINE_DISCUSSION,()->{});
  fixture.append(app,s,v.chapterId());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->dialogue.requireWithinDeadline(reply));
  assertEquals(0,MySqlChapterMemoryTest.calls.get());
 }}
 @Test void ordinaryStudioHttpConversationRunsSearchThenChapterRecallAndReplaysWithoutAnotherCall() throws Exception {
  try(var app=new SpringApplicationBuilder(ShinianJavaApplication.class,MySqlChapterMemoryTest.Fixed.class,Routes.class)
   .web(WebApplicationType.SERVLET).profiles("mysql").run("--server.port=0","--spring.main.banner-mode=off","--logging.level.root=WARN",
   "--agent.memory.chapter.enabled=false","--agent.cases.enabled=false","--storage.snapshot-file="+dir.resolve("unused.json"))){
   var s=fixture.prepare(app);var v=fixture.adopt(app,s,null);var before=app.getBean(ChapterStore.class).read(s.work());var tasks=app.getBean(ChapterMemoryStore.class).list(s.work());
   var chats=app.getBean(WorkConversationService.class);chats.addUserMessage(s.work(),s.chat(),"原先决定让信使留在城门。");
   var model=app.getBean(ModelClient.class);var step=new AtomicInteger();
   doReturn(true).when(model).supportsToolCalling();doReturn("fixed").when(model).modelName();doReturn("fixed-tools").when(model).toolProtocol();
   doAnswer(call->{
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"对话模型不能持有数据库事务");
    @SuppressWarnings("unchecked") var tools=(List<ToolDefinition>)call.getArgument(2);
    assertTrue(tools.stream().anyMatch(t->t.name().equals("read_story_memory")));
    int index=step.getAndIncrement();
    if(index==0)return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("find","function","search_conversation_history",
     "{\"query\":\"信使\",\"beforeIndex\":2,\"limit\":1}"))),"tool_calls");
    if(index==1){
     @SuppressWarnings("unchecked") var history=(List<ToolMessage>)call.getArgument(1);
     assertTrue(history.get(history.size()-1).content().contains("原先决定"));
     return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("source","function","read_chapter_source",source(v)))),"tool_calls");
    }
    @SuppressWarnings("unchecked") var history=(List<ToolMessage>)call.getArgument(1);assertTrue(history.get(history.size()-1).content().contains("CURRENT_ADOPTED"));
    return new ToolModelCompletion(ToolMessage.assistant("会话消息 1 说信使留城；第一章 v1 正文是信使尚未回来，两处依据有差别。本轮只回查，没有修改。"),"stop");
   }).when(model).completeWithTools(anyString(),anyList(),anyList(),anyInt(),anyLong());
   int port=((org.springframework.boot.web.server.context.WebServerApplicationContext)app).getWebServer().getPort();
   var client=HttpClient.newHttpClient();String url="http://127.0.0.1:"+port+"/works/"+s.work()+"/conversations/"+s.chat()+"/turns";
   String body=json.writeValueAsString(new com.shinianjava.application.studio.StudioTurnRequest("memory-recall","查一下信使的旧讨论和第一章出处，不要改稿",2,1));
   var request=HttpRequest.newBuilder(URI.create(url)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
   var response=client.send(request,HttpResponse.BodyHandlers.ofString());assertEquals(200,response.statusCode());
   var result=json.readTree(response.body());assertEquals("COMPLETED",result.path("outcome").asText(),response.body());
   assertEquals(2,result.path("dialogueTrace").path("toolAttempts").asInt());assertEquals(3,step.get());
   assertEquals(result,json.readTree(client.send(request,HttpResponse.BodyHandlers.ofString()).body()));assertEquals(3,step.get());
   assertEquals(before,app.getBean(ChapterStore.class).read(s.work()));assertEquals(tasks,app.getBean(ChapterMemoryStore.class).list(s.work()));assertEquals(0,MySqlChapterMemoryTest.calls.get());
  }
 }
}
