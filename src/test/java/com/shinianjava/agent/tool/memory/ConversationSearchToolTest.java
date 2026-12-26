package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.outline.OutlineVersionService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ConversationSearchToolTest {
 final JsonMapper json=new JsonMapper();
 DialogueContext context(List<ChatMessage> messages){
  var work=new WorkService().create("虚构城门");
  return new DialogueContext(work,"chat",new WorkRequirementSnapshot(work.id(),0,List.of()),
    new com.shinianjava.writing.outline.OutlineReviewSnapshot(work.id(),List.of()),messages);
 }
 @Test void findsEarlierExactWordsWithOriginalIndexesAndDoesNotSearchTheCurrentRequest(){
  var tool=new ConversationSearchTool().bind(context(List.of(new ChatMessage("user","钥匙留给守将"),
    new ChatMessage("assistant","建议把钥匙交给信使"),new ChatMessage("user","查查钥匙"))));
  var result=tool.execute("{\"query\":\"钥匙\",\"beforeIndex\":2,\"limit\":1}");
  var node=json.readTree(result.content());assertEquals("OK",result.status());
  assertEquals(1,node.path("messages").get(0).path("messageIndex").asInt());
  assertEquals("assistant",node.path("messages").get(0).path("role").asText());
  assertEquals(1,node.path("nextBeforeIndex").asInt());
  var next=json.readTree(tool.execute("{\"query\":\"钥匙\",\"beforeIndex\":1,\"limit\":1}").content());
  assertEquals(0,next.path("messages").get(0).path("messageIndex").asInt());
  assertFalse(next.path("hasEarlier").asBoolean());assertFalse(next.path("executionAuthority").asBoolean());
 }
 @Test void excerptCentersOnMatchAndRetainsSourceOffsets(){
  String original="前".repeat(2000)+"🗝钥匙"+"后".repeat(2000);
  var tool=new ConversationSearchTool().bind(context(List.of(new ChatMessage("user",original),new ChatMessage("user","查查钥匙"))));
  var n=json.readTree(tool.execute("{\"query\":\"钥匙\",\"beforeIndex\":1,\"limit\":6}").content()).path("messages").get(0);
  assertTrue(n.path("content").asText().contains("钥匙"));assertTrue(n.path("truncated").asBoolean());
  assertEquals(original.substring(n.path("start").asInt(),n.path("end").asInt()),n.path("content").asText());
  assertTrue(n.path("content").asText().length()<=1000);
 }
 @Test void rejectsUnknownScopeDuplicateFieldsTrailingDataAndBadLimits(){
  var tool=new ConversationSearchTool().bind(context(List.of(new ChatMessage("user","查询"))));
  for(String args:List.of("{}","null","{\"query\":\"\",\"beforeIndex\":0,\"limit\":1}",
    "{\"query\":\"词\",\"beforeIndex\":1,\"limit\":1}","{\"query\":\"词\",\"beforeIndex\":0,\"limit\":7}",
    "{\"query\":\"词\",\"beforeIndex\":0,\"limit\":1,\"workId\":\"other\"}",
    "{\"query\":\"词\",\"query\":\"另词\",\"beforeIndex\":0,\"limit\":1}",
    "{\"query\":\"词\",\"beforeIndex\":0,\"limit\":1} {}"))assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute(args).status(),args);
 }
 @Test void noMatchDoesNotInventConversationOrAuthorizeChanges(){
  var tool=new ConversationSearchTool().bind(context(List.of(new ChatMessage("user","守城"),new ChatMessage("user","找前文"))));
  var r=tool.execute("{\"query\":\"飞船\",\"beforeIndex\":1,\"limit\":6}");
  assertEquals("NOT_FOUND",r.status());var n=json.readTree(r.content());assertEquals(0,n.path("messages").size());
  assertEquals("LITERAL",n.path("matchMode").asText());assertFalse(n.path("executionAuthority").asBoolean());
 }
}
