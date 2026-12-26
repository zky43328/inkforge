package com.shinianjava.agent.tool.memory;

import com.shinianjava.application.memory.ChapterMemoryRecallService;
import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StoryMemoryToolsTest {
 final JsonMapper json=new JsonMapper();
 final ChapterMemoryRecallService service=mock(ChapterMemoryRecallService.class);
 DialogueContext context;
 final String id="00000000-0000-0000-0000-000000000001";
 Version first,second;
 ChapterMemoryRecallService.Frozen frozen;
 @BeforeEach void fixture(){
  var work=new WorkService().create("虚构守城");String w=work.id();
  context=new DialogueContext(work,"chat",new WorkRequirementSnapshot(w,0,List.of()),new OutlineReviewSnapshot(w,List.of()),List.of(new ChatMessage("user","钥匙在哪")));
  var basis=new Basis(1,0,1,List.of());
  first=new Version(w,"chapter",1,"城门","守将留在城门。钥匙在守将手里。", "GENERATE",null,null,"chat",0,basis,null);
  second=new Version(w,"chapter",2,"城门新稿","守将已把钥匙交给信使。", "REVISE",1,null,"chat",0,basis,null);
  var e=new ChapterDigest.Evidence(0,7,"守将留在城门。");
  var story=new StoryDelta(List.of(new StoryDelta.Character(id,"守将",List.of("阿城"),List.of(e))),List.of(
    new StoryDelta.Fact(StoryDelta.Kind.STATE,id,"位置",null,"城门",StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,null,List.of(e)),
    new StoryDelta.Fact(StoryDelta.Kind.STATE,id,"位置",null,"王宫",StoryDelta.Frame.DREAM,id,StoryDelta.Time.CURRENT,null,List.of(e))));
  var digest=new ChapterDigest(w,"chapter",1,basis,ChapterDigest.hash(first),ChapterDigest.PROTOCOL,"fixed",
    List.of(new ChapterDigest.Item(ChapterDigest.Kind.END_STATE,ChapterDigest.Frame.NARRATED,"守将留守城门",List.of(e))),story);
  var lib=new Library(4,List.of(new Document(w,"chapter",1,1,2,List.of(first,second))));
  var view=new ChapterDigestView(w,4,List.of(new ChapterDigestView.Entry(new Ref("chapter",1),1,"SUCCEEDED",1,null,digest)));
  frozen=new ChapterMemoryRecallService.Frozen(w,lib,view,StoryProjection.build(w,4,List.of(first),view));
  when(service.freeze(w)).thenReturn(frozen);
 }
 String args(String section,String query,String entity,int offset,int limit){return json.writeValueAsString(Map.of("section",section,"query",query,"entityId",entity,"offset",offset,"limit",limit));}
 @Test void currentFactsCanBeFoundByAliasWithoutPromotingDreamsOrReturningFullQuotes(){
  var tool=new StoryMemoryTool(service).bind(context);
  var r=tool.execute(args("CURRENT","阿城","",0,6));var n=json.readTree(r.content());
  assertEquals("OK",r.status());assertEquals("READY",n.path("availability").asText());assertFalse(n.path("executionAuthority").asBoolean());
  assertEquals(1,n.path("items").size());var f=n.path("items").get(0);
  assertEquals("城门",f.path("value").asText());assertEquals("NARRATED",f.path("frame").asText());
  assertEquals(1,f.path("source").path("version").asInt());assertEquals(ChapterDigest.hash(first),f.path("sourceHash").asText());
  assertFalse(f.path("evidence").get(0).has("quote"));assertEquals(7,f.path("evidence").get(0).path("end").asInt());
  var dreams=json.readTree(tool.execute(args("PERSPECTIVES","",id,0,6)).content());
  assertEquals("DREAM",dreams.path("items").get(0).path("frame").asText());
 }
 @Test void directoriesExposeOnlyThisWorksChapterHeadsAndStableCharacters(){
  var tool=new StoryMemoryTool(service).bind(context);
  var chapters=json.readTree(tool.execute(args("CHAPTERS","","",0,1)).content());
  var item=chapters.path("items").get(0);assertEquals("chapter",item.path("chapterId").asText());assertEquals(1,item.path("acceptedVersion").asInt());
  assertEquals(2,item.path("pendingVersion").asInt());assertFalse(item.has("content"));
  var characters=json.readTree(tool.execute(args("CHARACTERS","阿城","",0,6)).content());assertEquals(id,characters.path("items").get(0).path("id").asText());
  assertEquals("NOT_FOUND",tool.execute(args("CURRENT","不存在","",0,6)).status());
 }
 @Test void sourceReaderLabelsPendingAndHistoricalAndNeverSubstitutesTheDisplayedDraft(){
  var tool=new ChapterSourceTool(service).bind(context);
  var current=json.readTree(tool.execute(sourceArgs("chapter",1,0,7)).content());
  assertEquals("CURRENT_ADOPTED",current.path("sourceState").asText());assertEquals("守将留在城门。",current.path("content").asText());
  assertTrue(current.path("hasMore").asBoolean());assertEquals(7,current.path("nextStart").asInt());
  var pending=json.readTree(tool.execute(sourceArgs("chapter",2,0,100)).content());
  assertEquals("PENDING_REVIEW",pending.path("sourceState").asText());assertEquals(second.content(),pending.path("content").asText());
  assertFalse(pending.path("currentStorySource").asBoolean());
  assertEquals("NOT_FOUND",tool.execute(sourceArgs("other-work-chapter",1,0,100)).status());
  assertEquals("NOT_FOUND",tool.execute(sourceArgs("chapter",3,0,100)).status());
 }
 @Test void skipsPreviouslyReadRangesAfterClampingToEndAndAllowsNewContent() {
  var tool = new ChapterSourceTool(service).bind(context);
  int end = first.content().length();
  assertEquals("OK", tool.execute(sourceArgs("chapter", 1, 0, 7)).status());
  assertEquals("OK", tool.execute(sourceArgs("chapter", 1, 7, end - 7)).status());
  var reread = tool.execute(sourceArgs("chapter", 1, 0, 400));
  assertEquals("ALREADY_READ", reread.status());
  var detail = json.readTree(reread.content());
  assertEquals(end, detail.path("end").asInt());
  assertFalse(detail.path("hasMore").asBoolean());
  assertFalse(detail.has("content"));
  assertTrue(detail.path("message").asText().contains("此前的工具结果"));
  assertEquals("OK", tool.execute(sourceArgs("chapter", 2, 0, 400)).status());
  assertEquals("OK", new ChapterSourceTool(service).bind(context).execute(sourceArgs("chapter", 1, 0, 400)).status());
 }
 @Test void gapBetweenReadsCanStillBeRetrieved() {
  var tool = new ChapterSourceTool(service).bind(context);
  assertEquals("OK", tool.execute(sourceArgs("chapter", 1, 0, 3)).status());
  assertEquals("OK", tool.execute(sourceArgs("chapter", 1, 5, 5)).status());
  assertEquals("OK", tool.execute(sourceArgs("chapter", 1, 2, 5)).status());
  assertEquals("ALREADY_READ", tool.execute(sourceArgs("chapter", 1, 0, 10)).status());
 }
 String sourceArgs(String chapter,int version,int start,int length){return json.writeValueAsString(Map.of("chapterId",chapter,"version",version,"start",start,"length",length));}
 @Test void rejectedArgumentsDoNotExpandScopeAndResponsesStayBounded(){
  var story=new StoryMemoryTool(service).bind(context);var source=new ChapterSourceTool(service).bind(context);
  for(String s:List.of(args("WORLD","","",0,1),args("CURRENT","","other-work-id",0,1),args("CURRENT","","",-1,1),args("CURRENT","","",0,7),"null"))
   assertEquals("INVALID_TOOL_ARGUMENTS",story.execute(s).status());
  for(String s:List.of(sourceArgs("chapter",1,-1,100),sourceArgs("chapter",1,0,2001),sourceArgs("chapter",1,1000,1),"{}",sourceArgs("chapter",1,0,1)+" {}"))
   assertEquals("INVALID_TOOL_ARGUMENTS",source.execute(s).status());
  assertTrue(story.execute(args("CURRENT","","",0,6)).content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=24576);
 }
 @Test void sourceChangeIsRejectedBeforeReadAndAgainBeforeReply(){
  var tool=new ChapterSourceTool(service).bind(context);
  doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"changed"))
    .when(service).requireUnchanged(frozen);
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->tool.execute(sourceArgs("chapter",1,0,10)));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,tool::verifyBasis);
 }
 @Test void summariesCarryFrameAndSourceAndEmptyPagesTerminate(){
  var tool=new StoryMemoryTool(service).bind(context);
  var result=tool.execute(args("SUMMARIES","守将","",0,1));assertEquals("OK",result.status());
  var n=json.readTree(result.content());var item=n.path("items").get(0);
  assertEquals("守将留守城门",item.path("text").asText());assertEquals("NARRATED",item.path("frame").asText());
  assertEquals("chapter",item.path("source").path("chapterId").asText());assertFalse(n.path("hasMore").asBoolean());
  var end=json.readTree(tool.execute(args("SUMMARIES","守将","",1,1)).content());
  assertEquals("NOT_FOUND",end.path("status").asText());assertEquals(1,end.path("nextOffset").asInt());assertFalse(end.path("hasMore").asBoolean());
 }
 @Test void sourceReaderDoesNotSplitEmojiOrOverflowLargeOffsets(){
  var original=new Version(first.workId(),first.chapterId(),1,"城门","🗝守将",first.changeKind(),null,null,"chat",0,first.basis(),null);
  var lib=new Library(5,List.of(new Document(first.workId(),"chapter",1,null,1,List.of(original))));
  var view=new ChapterDigestView(first.workId(),5,List.of());
  var f=new ChapterMemoryRecallService.Frozen(first.workId(),lib,view,StoryProjection.build(first.workId(),5,List.of(),view));
  when(service.freeze(first.workId())).thenReturn(f);var tool=new ChapterSourceTool(service).bind(context);
  assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute(sourceArgs("chapter",1,1,2)).status());
  assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute(sourceArgs("chapter",1,0,1)).status());
  var n=json.readTree(tool.execute(sourceArgs("chapter",1,0,2)).content());assertEquals("🗝",n.path("content").asText());assertEquals(2,n.path("nextStart").asInt());
  assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute(sourceArgs("chapter",1,Integer.MAX_VALUE,100)).status());
 }
}
