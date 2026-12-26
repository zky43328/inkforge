package com.shinianjava.application.memory;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.*;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.story.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeRetractionIdTest {
 final KnowledgeTransitionContextTest f=new KnowledgeTransitionContextTest();
 final JsonMapper json=new JsonMapper();
 final List<StoryIdentityCatalog.Identity> ids=List.of(new StoryIdentityCatalog.Identity(f.A,"许照",List.of()));
 String targetId;
 ObjectNode output(JsonNode input){
  targetId=input.path("priorKnowledge").get(0).path("id").asString();
  assertFalse(targetId.isBlank(),"Program must supply a retraction target ID");
  String evidence=input.path("evidenceSegments").get(0).path("id").asString();
  var root=json.createObjectNode();root.put("schemaVersion","chapter-digest-evidence-v2");root.putArray("items");
  var story=root.putObject("story");var person=story.putArray("characters").addObject();
  person.put("ref",f.A);person.put("name","许照");person.putArray("aliases");person.putArray("evidenceIds").add(evidence);
  story.putArray("facts");var remove=story.putArray("retractions").addObject();
  remove.put("targetId",targetId);remove.putArray("evidenceIds").add(evidence);
  return root;
 }
 ModelClient client(Consumer<ObjectNode> change)throws Exception{
  var model=mock(ModelClient.class);when(model.modelName()).thenReturn("fixed");
  when(model.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(call->{
   List<ChatMessage> messages=call.getArgument(1);var input=json.readTree(messages.get(0).content());
   var response=output(input);change.accept(response);return new ModelCompletion(json.writeValueAsString(response),"stop",false);
  });return model;
 }
 ChapterDigest generate(ModelClient model)throws Exception{return new ChatChapterDigestGenerator(model).generate(f.next,ids,f.context());}
 @Test void programBindsExactOldFieldsAndCurrentEvidenceWithoutModelCopyingTime()throws Exception{
  var digest=generate(client(r->{}));var fact=digest.story().facts().get(0);var old=f.context().entries().get(0);
  assertEquals(StoryDelta.Change.REMOVE,fact.change());assertEquals(old.subject(),fact.subject());assertEquals(old.predicate(),fact.predicate());
  assertEquals(old.target(),fact.target());assertEquals(old.value(),fact.value());assertEquals(old.frame(),fact.frame());
  assertEquals(old.holder(),fact.holder());assertEquals(StoryDelta.Time.CURRENT,fact.time());assertNull(fact.storyTime());
  assertEquals(f.next.content(),fact.evidence().get(0).quote());assertTrue(digest.matches(f.next));
 }
 @Test void correctionUsesSameTargetBinding()throws Exception{
  var model=client(r->{});var previous=f.digest(f.next,List.of());
  var candidate=new ChatMemoryCorrectionGenerator(model).generate(f.next,previous,ids,"纠正误信",f.context());
  assertEquals("援军明早到",candidate.story().facts().get(0).value());assertTrue(candidate.matches(f.next));
 }
 @Test void unknownAndDuplicateTargetsAreRejected()throws Exception{
  assertThrows(IllegalArgumentException.class,()->generate(client(r->((ObjectNode)r.path("story").path("retractions").get(0)).put("targetId","foreign"))));
  assertThrows(IllegalArgumentException.class,()->generate(client(r->{var rows=(tools.jackson.databind.node.ArrayNode)r.path("story").path("retractions");rows.add(rows.get(0).deepCopy());})));
 }
 @Test void copiedTimeAndOtherExtraTargetFieldsAreRejected()throws Exception{
  for(String field:List.of("time","storyTime","value"))assertThrows(IllegalArgumentException.class,()->generate(client(r->((ObjectNode)r.path("story").path("retractions").get(0)).put(field,"PAST"))));
 }
 @Test void currentSourceEvidenceAndDeclaredCharactersRemainRequired()throws Exception{
  assertThrows(IllegalArgumentException.class,()->generate(client(r->((ObjectNode)r.path("story").path("retractions").get(0)).putArray("evidenceIds").add(new ChapterEvidenceCatalog(f.old).segments().get(0).id()))));
  assertThrows(IllegalArgumentException.class,()->generate(client(r->((ObjectNode)r.path("story")).putArray("characters"))));
 }
 @Test void factsCannotBypassTargetSelectionWithLegacyKnowledgeRemove()throws Exception{
  assertThrows(IllegalArgumentException.class,()->generate(client(r->{
   var story=(ObjectNode)r.path("story");story.putArray("retractions");
   var fact=story.withArray("facts").addObject();fact.put("kind","KNOWLEDGE");fact.put("subject",f.A);fact.put("predicate","误信");fact.putNull("target");
   fact.put("value","援军明早到");fact.put("frame","CHARACTER_BELIEF");fact.put("holder",f.A);fact.put("time","CURRENT");fact.putNull("storyTime");fact.put("change","REMOVE");fact.putArray("evidenceIds").add(new ChapterEvidenceCatalog(f.next).segments().get(0).id());
  })));
 }
 @Test void combinedFactBudgetCannotBeBypassedWithSeparateRetractions()throws Exception{
  assertThrows(IllegalArgumentException.class,()->generate(client(r->{
   var facts=((ObjectNode)r.path("story")).withArray("facts");
   for(int i=0;i<32;i++){var fact=facts.addObject();fact.put("kind","STATE");fact.put("subject",f.A);fact.put("predicate","状态"+i);fact.putNull("target");fact.put("value","守城");fact.put("frame","NARRATED");fact.putNull("holder");fact.put("time","CURRENT");fact.putNull("storyTime");fact.put("change","SET");fact.putArray("evidenceIds").add(new ChapterEvidenceCatalog(f.next).segments().get(0).id());}
  })));
 }
 @Test void priorWireIsRejectedByLiveGenerationRatherThanSilentlyRepaired()throws Exception{
  assertThrows(IllegalArgumentException.class,()->generate(client(r->{r.put("schemaVersion","chapter-digest-evidence-v1");((ObjectNode)r.path("story")).remove("retractions");})));
 }
 @Test void idsAreStableButChangeWithSourceOrPriorCatalog()throws Exception{
  var first=client(r->{});generate(first);String id=targetId;generate(first);assertEquals(id,targetId);
  var old=f.context();var row=old.entries().get(0);
  var changed=new KnowledgeTransitionContext(old.workId(),old.chapterId(),old.version(),old.sourceHash(),List.of(new KnowledgeTransitionContext.Entry(row.source(),row.sourceHash(),row.subject(),row.predicate(),row.target(),"其他命题",row.frame(),row.holder(),row.time(),row.storyTime())));
  var model=client(r->((ObjectNode)r.path("story").path("retractions").get(0)).put("targetId",id));
  assertThrows(IllegalArgumentException.class,()->new ChatChapterDigestGenerator(model).generate(f.next,ids,changed));
  var another=f.source("another",List.of());
  var cross=new KnowledgeTransitionContext(another.workId(),another.chapterId(),another.version(),ChapterDigest.hash(another),old.entries());
  assertThrows(IllegalArgumentException.class,()->new ChatChapterDigestGenerator(model).generate(another,ids,cross));
 }
}
