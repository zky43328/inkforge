package com.shinianjava.persistence;
import com.shinianjava.application.memory.*;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m4b_1225.*")
class MySqlKnowledgeTransitionTest {
 @TempDir Path dir;
 final MySqlChapterMemoryTest fixture=new MySqlChapterMemoryTest();
 static final String ID="00000000-0000-0000-0000-000000000001";
 @BeforeEach void setup(){fixture.dir=dir;fixture.reset();}
 void adoptNext(org.springframework.context.ConfigurableApplicationContext app,MySqlChapterMemoryTest.Space space){
  var store=app.getBean(ChapterStore.class);var lib=store.read(space.work());
  var refs=lib.chapters().stream().map(d->new Ref(d.id(),d.acceptedVersion())).toList();
  var v=store.append(space.work(),lib,null,space.chat(),0,"GENERATE","信使归来","守将看见信使归来，明白此前以为信使未归来的认知已失效。城门完好。",new Basis(1,0,1,refs),null,null,List.of());
  store.adopt(space.work(),store.read(space.work()),v.chapterId(),v.version());
 }
 ChapterDigest digest(Version s,boolean retract,boolean invalid){
  var e=new ChapterDigest.Evidence(0,s.content().length(),s.content());
  var facts=new ArrayList<StoryDelta.Fact>();
  facts.add(new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,ID,"城门状态",null,"完好",StoryDelta.Frame.NARRATED,ID,StoryDelta.Time.CURRENT,null,List.of(e)));
  facts.add(new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,ID,"信使状态",null,invalid?"未登记的命题":"未归来",StoryDelta.Frame.CHARACTER_BELIEF,ID,StoryDelta.Time.CURRENT,null,List.of(e),retract?StoryDelta.Change.REMOVE:StoryDelta.Change.SET));
  if(retract)facts.add(new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,ID,"信使状态",null,"已归来",StoryDelta.Frame.NARRATED,ID,StoryDelta.Time.CURRENT,null,List.of(e)));
  return new ChapterDigest(s.workId(),s.chapterId(),s.version(),s.basis(),ChapterDigest.hash(s),ChapterDigest.PROTOCOL,"fixed",List.of(),new StoryDelta(List.of(new StoryDelta.Character(ID,"守将",List.of(),List.of(e))),facts));
 }
 @Test void servicePassesPriorKnowledgeAndRestartRetainsReplacementWithoutReextracting(){
  MySqlChapterMemoryTest.Space space;Object before;
  try(var app=fixture.open()){
   space=fixture.prepare(app);fixture.adopt(app,space,null);var service=app.getBean(ChapterMemoryService.class);
   MySqlChapterMemoryTest.output.set(s->digest(s,false,false));assertEquals("SUCCEEDED",service.process(space.work(),null,0,null,false).outcome());
   assertTrue(MySqlChapterMemoryTest.seenPrior.get().entries().isEmpty());
   adoptNext(app,space);MySqlChapterMemoryTest.output.set(s->digest(s,true,false));
   assertEquals("SUCCEEDED",service.process(space.work(),null,0,null,false).outcome());assertEquals(2,MySqlChapterMemoryTest.seenPrior.get().entries().size());
   var known=service.story(space.work()).forCharacter(ID).knowledge();assertEquals(2,known.size());assertTrue(known.stream().anyMatch(f->f.value().equals("已归来")));assertFalse(known.stream().anyMatch(f->f.value().equals("未归来")));
   assertTrue(known.stream().anyMatch(f->f.predicate().equals("城门状态")));before=service.story(space.work());
  }
  try(var app=fixture.open()){assertEquals(before,app.getBean(ChapterMemoryService.class).story(space.work()));assertEquals(2,MySqlChapterMemoryTest.calls.get());}
 }
 @Test void invalidRetractionIsRejectedWithoutUndoingAdoptionOrPriorMemory(){try(var app=fixture.open()){
  var space=fixture.prepare(app);fixture.adopt(app,space,null);var service=app.getBean(ChapterMemoryService.class);
  MySqlChapterMemoryTest.output.set(s->digest(s,false,false));service.process(space.work(),null,0,null,false);
  adoptNext(app,space);var prose=app.getBean(ChapterStore.class).read(space.work());MySqlChapterMemoryTest.output.set(s->digest(s,true,true));
  assertEquals("FAILED",service.process(space.work(),null,0,null,false).outcome());assertEquals(prose,app.getBean(ChapterStore.class).read(space.work()));
  assertEquals(1,service.story(space.work()).covered().size());assertEquals(2,service.story(space.work()).forCharacter(ID).knowledge().size());
 }}
}
