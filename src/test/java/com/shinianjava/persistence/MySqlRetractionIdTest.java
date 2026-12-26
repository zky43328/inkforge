package com.shinianjava.persistence;

import com.shinianjava.application.memory.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.*;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Path;
import java.util.*;
import static com.shinianjava.application.memory.MemoryTurnInterpreter.Action.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m4b_1225.*")
class MySqlRetractionIdTest {
 @TempDir Path dir;
 final MySqlMemoryCorrectionTest f=new MySqlMemoryCorrectionTest();
 final MySqlKnowledgeTransitionTest transition=new MySqlKnowledgeTransitionTest();
 @BeforeEach void reset(){f.dir=dir;f.reset();}
 ModelClient model(boolean invalid)throws Exception{
  var json=new JsonMapper();var model=mock(ModelClient.class);when(model.modelName()).thenReturn("fixed-id-contract");
  when(model.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(call->{
   assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
   List<ChatMessage> messages=call.getArgument(1);var input=json.readTree(messages.get(0).content());
   assertEquals(2,input.path("priorKnowledge").size());
   String target=null;for(var row:input.path("priorKnowledge"))if(row.path("knowledge").path("predicate").asString().equals("信使状态"))target=row.path("id").asString();
   assertNotNull(target);String evidence=input.path("evidenceSegments").get(0).path("id").asString();
   var root=json.createObjectNode();root.put("schemaVersion","chapter-digest-evidence-v2");var items=root.putArray("items");
   if(input.has("authorNote")){var item=items.addObject();item.put("kind","EVENT");item.put("frame","NARRATED");item.put("text","守将看见信使归来，旧认知已失效");item.putArray("evidenceIds").add(evidence);}
   var story=root.putObject("story");
   var person=story.putArray("characters").addObject();person.put("ref",transition.ID);person.put("name","守将");person.putArray("aliases");person.putArray("evidenceIds").add(evidence);
   var fact=story.putArray("facts").addObject();fact.put("kind","KNOWLEDGE");fact.put("subject",transition.ID);fact.put("predicate","信使状态");fact.putNull("target");fact.put("value","已归来");fact.put("frame","NARRATED");fact.put("holder",transition.ID);fact.put("time","CURRENT");fact.putNull("storyTime");fact.put("change","SET");fact.putArray("evidenceIds").add(evidence);
   var remove=story.putArray("retractions").addObject();remove.put("targetId",invalid?"foreign-target":target);remove.putArray("evidenceIds").add(evidence);
   return new ModelCompletion(json.writeValueAsString(root),"stop",false);
  });return model;
 }
 @Test void extractionAndAuthorConfirmedCorrectionPersistAndRecoverExactTargets()throws Exception{
  MySqlChapterMemoryTest.Space space;Object projection,prose;
  try(var app=f.open(false)){
   space=f.fixture.prepare(app);f.fixture.adopt(app,space,null);
   MySqlChapterMemoryTest.output.set(s->transition.digest(s,false,false));var service=app.getBean(ChapterMemoryService.class);
   assertEquals("SUCCEEDED",service.process(space.work(),null,0,null,false).outcome());transition.adoptNext(app,space);
   var model=model(false);MySqlChapterMemoryTest.output.set(s->{try{return new ChatChapterDigestGenerator(model).generate(s,MySqlChapterMemoryTest.seenCatalog.get(),MySqlChapterMemoryTest.seenPrior.get());}catch(Exception e){throw new RuntimeException(e);}});
   assertEquals("SUCCEEDED",service.process(space.work(),null,0,null,false).outcome());
   var known=service.story(space.work()).forCharacter(transition.ID).knowledge();assertEquals(2,known.size());assertTrue(known.stream().anyMatch(k->k.value().equals("已归来")));assertTrue(known.stream().anyMatch(k->k.predicate().equals("城门状态")));assertFalse(known.stream().anyMatch(k->k.value().equals("未归来")));
   prose=app.getBean(ChapterStore.class).read(space.work());var tasks=app.getBean(ChapterMemoryStore.class).list(space.work());
   MySqlMemoryCorrectionTest.position.set(2);MySqlMemoryCorrectionTest.proposalGenerator.set(new ChatMemoryCorrectionGenerator(model));
   assertEquals("PROPOSED",f.turn(app,space,PROPOSE,"核对第二章旧认知撤销").code());assertEquals(tasks,app.getBean(ChapterMemoryStore.class).list(space.work()));
   assertEquals("APPLIED",f.turn(app,space,CONFIRM,"确认上述记忆候选").code());assertEquals(prose,app.getBean(ChapterStore.class).read(space.work()));
   projection=service.story(space.work());verify(model,times(2)).completeJson(anyString(),anyList(),eq(4096));
  }
  try(var app=f.open(false)){
   assertEquals(projection,app.getBean(ChapterMemoryService.class).story(space.work()));assertEquals(prose,app.getBean(ChapterStore.class).read(space.work()));
   assertTrue(app.getBean(MemoryCorrectionService.class).history(space.work(),0,1).get(0).effective());
  }
 }
 @Test void unknownTargetFailsWithoutChangingAdoptedProseOrPriorDigest()throws Exception{try(var app=f.open(false)){
  var space=f.fixture.prepare(app);f.fixture.adopt(app,space,null);MySqlChapterMemoryTest.output.set(s->transition.digest(s,false,false));
  var service=app.getBean(ChapterMemoryService.class);service.process(space.work(),null,0,null,false);transition.adoptNext(app,space);
  var prose=app.getBean(ChapterStore.class).read(space.work());var prior=app.getBean(ChapterMemoryStore.class).list(space.work()).get(0);var model=model(true);
  MySqlChapterMemoryTest.output.set(s->{try{return new ChatChapterDigestGenerator(model).generate(s,MySqlChapterMemoryTest.seenCatalog.get(),MySqlChapterMemoryTest.seenPrior.get());}catch(Exception e){throw new RuntimeException(e);}});
  assertEquals("FAILED",service.process(space.work(),null,0,null,false).outcome());assertEquals(prose,app.getBean(ChapterStore.class).read(space.work()));assertEquals(prior,app.getBean(ChapterMemoryStore.class).list(space.work()).get(0));assertEquals(1,service.story(space.work()).covered().size());
  verify(model,times(1)).completeJson(anyString(),anyList(),eq(4096));
 }}
}
