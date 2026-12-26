package com.shinianjava.application.memory;
import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.story.*;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class KnowledgeTransitionGeneratorTest {
 final KnowledgeTransitionContextTest fixture=new KnowledgeTransitionContextTest();
 String raw(){return """
 {"schemaVersion":"chapter-digest-v2","items":[],"story":{"characters":[{"ref":"%s","name":"许照","aliases":[],"quotes":["许照得知援军明早不会到。"]}],"facts":[
 {"kind":"KNOWLEDGE","subject":"%s","predicate":"误信","target":null,"value":"援军明早到","frame":"CHARACTER_BELIEF","holder":"%s","time":"CURRENT","storyTime":null,"change":"REMOVE","quotes":["许照得知援军明早不会到。"]},
 {"kind":"KNOWLEDGE","subject":"%s","predicate":"获知真相","target":null,"value":"援军明早不会到","frame":"NARRATED","holder":"%s","time":"CURRENT","storyTime":null,"change":"SET","quotes":["许照得知援军明早不会到。"]}]}}
 """.formatted(fixture.A,fixture.A,fixture.A,fixture.A,fixture.A);}
 @Test void extractionAndCorrectionReceiveSamePriorKnowledgeAndValidateRemovals()throws Exception{
  var client=mock(ModelClient.class);when(client.modelName()).thenReturn("fixed");
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(inv->{
   List<ChatMessage> messages=inv.getArgument(1);var root=new tools.jackson.databind.ObjectMapper().readTree(messages.get(0).content());
   var target=root.path("priorKnowledge").get(0);
   assertEquals(1,root.path("priorKnowledge").size());assertEquals("误信",target.path("knowledge").path("predicate").asString());
   assertFalse(target.path("knowledge").has("evidence"));assertTrue(target.path("id").isTextual());
   var json=new tools.jackson.databind.json.JsonMapper();
   var output=(tools.jackson.databind.node.ObjectNode)json.readTree(EvidenceWireFixtures.currentWire(fixture.next,raw()));
   var story=(tools.jackson.databind.node.ObjectNode)output.path("story");
   ((tools.jackson.databind.node.ArrayNode)story.path("facts")).remove(0);
   var removal=story.withArray("retractions").addObject();removal.put("targetId",target.path("id").asString());
   removal.putArray("evidenceIds").add(root.path("evidenceSegments").get(0).path("id").asString());
   return new ModelCompletion(json.writeValueAsString(output),"stop",false);
  });
  var ids=List.of(new StoryIdentityCatalog.Identity(fixture.A,"许照",List.of()));
  var digest=new ChatChapterDigestGenerator(client).generate(fixture.next,ids,fixture.context());assertEquals(2,digest.story().facts().size());
  assertTrue(new ChatMemoryCorrectionGenerator(client).generate(fixture.next,digest,ids,"纠正记忆",fixture.context()).matches(fixture.next));
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(EvidenceWireFixtures.completion(fixture.next,raw().replace("\"value\":\"援军明早到\"","\"value\":\"其他秘密\"")));
  assertThrows(IllegalArgumentException.class,()->new ChatChapterDigestGenerator(client).generate(fixture.next,ids,fixture.context()));
 }
 @Test void guidanceSeparatesPriorBeliefsFromCurrentEvidence(){
  String prompt=BuiltinPrompt.CHAPTER_DIGEST.text();assertTrue(prompt.contains("priorKnowledge"));assertTrue(prompt.contains("REMOVE"));assertTrue(prompt.contains("先撤销"));
 }
}
