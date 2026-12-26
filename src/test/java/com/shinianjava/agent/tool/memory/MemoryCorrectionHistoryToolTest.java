package com.shinianjava.agent.tool.memory;
import com.shinianjava.application.memory.MemoryCorrectionService;
import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.llm.toolcalling.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MemoryCorrectionHistoryToolTest {
 final MemoryCorrectionService service=mock(MemoryCorrectionService.class);
 final com.shinianjava.writing.work.Work story=new WorkService().create("虚构历史测试");
 final String work=story.id();
 final DialogueContext context=new DialogueContext(story,"chat",new WorkRequirementSnapshot(work,0,List.of()),new OutlineReviewSnapshot(work,List.of()),List.of(new ChatMessage("user","查看记忆纠正历史")));
 MemoryCorrectionService.Audit audit(String id,String state,boolean effective){return new MemoryCorrectionService.Audit(new MemoryCorrection(work,id,"chat","op","chapter",1,1,"hash",1,"memory",0,1,"只纠正记忆","待审差异",null,null,state,2),effective);}
 @Test void paginationSeparatesAppliedFromCurrentlyEffectiveWithoutExposingFullNovels(){
  var tool=new MemoryCorrectionHistoryTool(service).bind(context);verifyNoInteractions(service);
  when(service.history(work,0,2)).thenReturn(List.of(audit("recent","APPLIED",true),audit("old","APPLIED",false)));
  var out=tool.execute("{\"offset\":0,\"limit\":1}");var n=MemoryToolJson.JSON.readTree(out.content());
  assertEquals("OK",out.status());assertEquals(1,n.path("items").size());assertTrue(n.path("hasMore").asBoolean());assertEquals(1,n.path("nextOffset").asInt());assertFalse(n.path("executionAuthority").asBoolean());
  assertTrue(n.path("items").get(0).path("effective").asBoolean());assertFalse(out.content().contains("before"));assertFalse(out.content().contains("待审差异"));
  when(service.history(work,1,2)).thenReturn(List.of(audit("old","APPLIED",false)));
  var old=MemoryToolJson.JSON.readTree(tool.execute("{\"offset\":1,\"limit\":1}").content()).path("items").get(0);
  assertEquals("APPLIED",old.path("state").asString());assertFalse(old.path("effective").asBoolean());
 }
 @Test void malformedArgumentsAndForeignScopesNeverReachStorage(){
  var tool=new MemoryCorrectionHistoryTool(service).bind(context);
  for(String args:List.of("{}","null","{\"offset\":0,\"limit\":6}","{\"offset\":-1,\"limit\":1}","{\"offset\":0,\"limit\":1,\"workId\":\"foreign\"}","{\"offset\":0,\"offset\":1,\"limit\":1}","{\"offset\":0,\"limit\":1} {}"))assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute(args).status());
  verifyNoInteractions(service);
 }
 @Test void auditChangeAfterReadBlocksCommittingAnOutdatedAnswer(){
  when(service.history(work,0,2)).thenReturn(List.of(audit("a","PROPOSED",false)));
  var tool=new MemoryCorrectionHistoryTool(service).bind(context);tool.execute("{\"offset\":0,\"limit\":1}");
  when(service.history(work,0,2)).thenReturn(List.of(audit("a","APPLIED",true)));
  assertEquals(409,assertThrows(org.springframework.web.server.ResponseStatusException.class,tool::verifyBasis).getStatusCode().value());
 }
 @Test void emptyPageDoesNotInventAnAppliedCorrection(){
  when(service.history(work,0,2)).thenReturn(List.of());
  var result=new MemoryCorrectionHistoryTool(service).bind(context).execute("{\"offset\":0,\"limit\":1}");
  var out=MemoryToolJson.JSON.readTree(result.content());assertEquals("NOT_FOUND",result.status());assertTrue(out.path("items").isEmpty());assertFalse(out.path("hasMore").asBoolean());
 }
 @Test void toolLoopReceivesAuditAndProducesAReplyWithoutAnyWriteCapability(){
  when(service.history(work,0,2)).thenReturn(List.of(audit("a","APPLIED",true)));
  var executor=new MemoryCorrectionHistoryTool(service).bind(context);var calls=new AtomicInteger();
  ToolCallingModel model=new ToolCallingModel(){
   public String modelName(){return "fixed";}public boolean supportsToolCalling(){return true;}public String toolProtocol(){return "fixed-tools";}
   public ToolModelCompletion completeWithTools(String p,List<ToolMessage> messages,List<ToolDefinition> tools,int tokens,long deadline){
    assertEquals(List.of("read_memory_corrections"),tools.stream().map(ToolDefinition::name).toList());
    if(calls.getAndIncrement()==0)return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("audit","function","read_memory_corrections","{\"offset\":0,\"limit\":1}"))),"tool_calls");
    assertTrue(messages.get(messages.size()-1).content().contains("\"effective\":true"));
    return new ToolModelCompletion(ToolMessage.assistant("第1章的记忆纠正已应用，当前仍生效；正文未修改。"),"stop");
   }
  };
  var loop=new ToolLoop(model,new ToolLoop.Limits(2,1,1,1000,30000,4096),System::nanoTime);
  var task=new ToolLoop.Task("run",work,"chat","查看历史",BuiltinPrompt.STUDIO_DISCUSSION.text(),List.of(ToolMessage.user("查看历史")),"read_memory_corrections","history","fixed",null,Map.of());
  var result=loop.run(task,Map.of("read_memory_corrections",executor),executor::verifyBasis);assertEquals(2,result.trace().modelCalls());assertEquals(1,result.trace().toolSuccesses());assertTrue(result.text().contains("仍生效"));
 }
 @Test void guidanceNamesAuditToolAndDistinguishesCorrectionHistoryFromStoryFacts(){
  assertTrue(BuiltinPrompt.STUDIO_DISCUSSION.text().contains("read_memory_corrections"));
  assertTrue(BuiltinPrompt.STUDIO_DOMAIN.text().contains("只查看、不修改"));
 }
}
