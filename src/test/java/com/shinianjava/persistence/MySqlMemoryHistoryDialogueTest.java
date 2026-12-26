package com.shinianjava.persistence;
import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.memory.*;
import com.shinianjava.application.studio.*;
import com.shinianjava.agent.context.*;
import com.shinianjava.agent.harness.*;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.agent.tool.memory.MemoryCorrectionHistoryTool;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.springframework.context.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.shinianjava.application.memory.MemoryTurnInterpreter.Action.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m4b_1225.*")
class MySqlMemoryHistoryDialogueTest {
 @TempDir Path dir;
 final MySqlMemoryCorrectionTest fixture=new MySqlMemoryCorrectionTest();
 static final AtomicInteger modelCalls=new AtomicInteger();
 @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
 static class Fixed {
  @Bean @Primary DialogueAgent historyDialogue(List<DialogueTool> tools){
   var client=mock(ModelClient.class);when(client.supportsToolCalling()).thenReturn(true);
   ToolCallingModel model=new ToolCallingModel(){
    public String modelName(){return "fixed-history";}public String toolProtocol(){return "fixed-tools";}
    public ToolModelCompletion completeWithTools(String prompt,List<ToolMessage> messages,List<ToolDefinition> definitions,int tokens,long deadline){
     assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
     assertTrue(definitions.stream().anyMatch(d->d.name().equals("read_memory_corrections")));
     if(modelCalls.getAndIncrement()==0)return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("history","function","read_memory_corrections","{\"offset\":0,\"limit\":5}"))),"tool_calls");
     var result=messages.get(messages.size()-1);assertEquals("tool",result.role());assertTrue(result.content().contains("\"effective\":true"));
     return new ToolModelCompletion(ToolMessage.assistant("查到第1章 v1的一条记忆纠正：已应用，当前仍生效。来源为本作品的纠正审计；本轮只查看。"),"stop");
    }
   };
   return new DialogueAgent(new ToolLoop(model,new ToolLoop.Limits(2,1,1,1000,30000,4096),System::nanoTime),client,tools);
  }
 }
 ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class,MySqlChapterMemoryTest.Fixed.class,MySqlMemoryCorrectionTest.Fixed.class,Fixed.class)
  .web(WebApplicationType.NONE).profiles("mysql").run("--spring.main.banner-mode=off","--logging.level.root=WARN","--agent.memory.chapter.enabled=true","--agent.cases.enabled=false","--storage.snapshot-file="+dir.resolve("unused.json"));}
 @Test void chatRouteQueriesActualAuditRepliesAndReplaysAcrossRestartWithoutChangingMemory(){
  fixture.dir=dir;fixture.reset();modelCalls.set(0);
  MySqlChapterMemoryTest.Space s;StudioTurnResult result;StudioTurnRequest request;Object prose;Object memory;Object audit;
  try(var app=open()){
   s=fixture.prepared(app);fixture.turn(app,s,PROPOSE,"纠正第一章摘要");fixture.turn(app,s,CONFIRM,"确认纠正");
   MySqlMemoryCorrectionTest.routeChoice.set(StudioIntentInterpreter.Route.CHAT);
   var chats=app.getBean(WorkConversationService.class);int count=chats.getMessages(s.work(),s.chat()).size();
   request=new StudioTurnRequest("readonly-history","查看本作品刚才的记忆纠正历史，告诉我哪次已生效；只查看，不提取、不修改。",count,1);
   prose=app.getBean(ChapterStore.class).read(s.work());memory=app.getBean(ChapterMemoryStore.class).list(s.work());audit=app.getBean(MemoryCorrectionService.class).history(s.work(),0,10);
   result=app.getBean(StudioDialogueService.class).turn(s.work(),s.chat(),request);assertNull(result.error());assertEquals("COMPLETED",result.outcome());
   assertEquals(count+2,result.messages().size());assertTrue(result.messages().get(result.messages().size()-1).content().contains("当前仍生效"));
   assertFalse(result.messages().get(result.messages().size()-1).content().contains("分类器文字"));
   assertEquals(1,result.dialogueTrace().toolSuccesses());assertEquals(2,result.dialogueTrace().modelCalls());
   assertEquals(prose,app.getBean(ChapterStore.class).read(s.work()));assertEquals(memory,app.getBean(ChapterMemoryStore.class).list(s.work()));assertEquals(audit,app.getBean(MemoryCorrectionService.class).history(s.work(),0,10));
   assertEquals(result,app.getBean(StudioDialogueService.class).turn(s.work(),s.chat(),request));assertEquals(2,modelCalls.get());
  }
  try(var app=open()){
   assertEquals(result,app.getBean(StudioDialogueService.class).turn(s.work(),s.chat(),request));assertEquals(2,modelCalls.get());
   assertEquals(prose,app.getBean(ChapterStore.class).read(s.work()));assertEquals(memory,app.getBean(ChapterMemoryStore.class).list(s.work()));assertEquals(audit,app.getBean(MemoryCorrectionService.class).history(s.work(),0,10));
  }
 }
}
