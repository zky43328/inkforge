package com.shinianjava.application.memory;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.memory.conversation.*;
import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.application.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.agent.routing.studio.*;
import com.shinianjava.llm.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ConversationMemoryIntegrationTest {
 @Test void sameSourceBoundSummaryReachesFirstDraftDomainAndChapterWithoutGrantingAuthority() throws Exception {
  var works=new WorkService();var work=works.create("虚构灯塔");var chats=new WorkConversationService(works);var conversation=chats.create(work.id()).id();
  var store=new InMemoryConversationDigestStore();
  chats.useMemory(new ConversationMemoryService(store,(w,c,m,f,t)->{
   assertFalse(Thread.holdsLock(chats),"生成摘要时不持有会话提交锁");
   return new ConversationDigest(w,c,f,t,ConversationDigest.hash(m,f,t),"conversation-digest-1","offline",
     List.of(new ConversationDigest.Item(ConversationDigest.Kind.PAUSE,"暂时只讨论，不采用",List.of(new ConversationDigest.Evidence(0,"暂不采用")))));
  },true,24576,8));
  for(int i=0;i<12;i++)if(i%2==0)chats.addUserMessage(work.id(),conversation,i==0?"暂不采用":"作者话"+i);else chats.addAssistantMessage(work.id(),conversation,i,"建议"+i);
  chats.addUserMessage(work.id(),conversation,"解释一下，不要改稿");
  var originals=chats.getMessages(work.id(),conversation);var view=chats.prepareMemory(work.id(),conversation,originals);
  assertEquals("READY",view.summaryStatus());
  var first=new FirstOutlineInput(work,new WorkRequirementSnapshot(work.id(),0,List.of()),originals).withMemory(view);
  var json=new tools.jackson.databind.ObjectMapper();var ref=json.valueToTree(first.modelReference());
  assertFalse(ref.has("messages"));assertEquals("PAUSE",ref.path("memory").path("summaries").get(0).path("items").get(0).path("kind").asString());
  assertEquals(originals.get(12),first.modelMessages(first.modelReference()).get(1));
  var client=mock(ModelClient.class);
  when(client.completeJson(anyString(),anyList(),eq(1024))).thenAnswer(call->{
   List<ChatMessage> sent=call.getArgument(1);assertEquals(originals.get(12),sent.get(sent.size()-1));
   assertEquals(1,json.readTree(sent.get(0).content()).path("memory").path("summaries").size());
   return new ModelCompletion("{\"route\":\"CHAT\",\"quote\":\"解释一下\",\"reply\":\"可以讨论\"}","stop",false);
  });
  var route=new DeepSeekStudioIntentInterpreter(client).interpret(new StudioIntentInterpreter.Input(originals,null,null,null,null,view));
  assertEquals(StudioIntentInterpreter.Route.CHAT,route.route());
  when(client.completeJson(anyString(),anyList())).thenAnswer(call->{
   List<ChatMessage> sent=call.getArgument(1);assertEquals(originals.get(12),sent.get(sent.size()-1));
   assertEquals(1,json.readTree(sent.get(0).content()).path("memory").path("summaries").size());
   // Even a quote that exists in a persisted summary cannot authorize a current operation.
   return new ModelCompletion("{\"action\":\"ADOPT\",\"quote\":\"暂不采用\",\"reply\":null,\"explicitAdoption\":true,\"hasConditions\":false,\"hasRevisionRequest\":false,\"restoreVersion\":null}","stop",false);
  });
  var chapter=new ChatChapterModel(client,8192,262144);
  assertEquals(ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE,assertThrows(ModelCallException.class,()->chapter.interpret(new ChapterModel.Input(originals,null,new Library(0,List.of()),new Display(null,null,0),view))).failureCode());
  assertEquals(originals,chats.getMessages(work.id(),conversation));assertEquals(1,store.list(work.id(),conversation).size());
 }
}
