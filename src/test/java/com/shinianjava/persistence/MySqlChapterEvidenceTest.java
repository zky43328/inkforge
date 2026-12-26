package com.shinianjava.persistence;
import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.memory.*;
import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.*;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m4b_1225.*")
class MySqlChapterEvidenceTest {
 @TempDir Path dir;
 static final AtomicBoolean invalid=new AtomicBoolean();static final AtomicInteger calls=new AtomicInteger();
 @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
 static class Fixed {
  @Bean @Primary ModelClient selectedEvidenceModel()throws Exception{
   var model=mock(ModelClient.class);when(model.modelName()).thenReturn("fixed-evidence");
   when(model.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(call->{
    assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());calls.incrementAndGet();
    List<ChatMessage> messages=call.getArgument(1);var json=new JsonMapper();var input=json.readTree(messages.get(0).content());var segments=input.path("evidenceSegments");assertTrue(segments.size()>0);
    var segment=segments.get(segments.size()-1);String id=invalid.get()?"unknown":segment.path("id").asString();
    return new ModelCompletion(json.writeValueAsString(Map.of("schemaVersion","chapter-digest-evidence-v2","items",List.of(Map.of("kind","END_STATE","frame","NARRATED","text",segment.path("text").asString(),"evidenceIds",List.of(id))),"story",Map.of("characters",List.of(),"facts",List.of(),"retractions",List.of()))),"stop",false);
   });return model;
  }
 }
 ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class,Fixed.class).web(WebApplicationType.NONE).profiles("mysql").run("--spring.main.banner-mode=off","--logging.level.root=WARN","--agent.memory.chapter.enabled=true","--storage.snapshot-file="+dir.resolve("unused.json"));}
 @Test void anchorsPersistAsExactLegacyCompatibleEvidenceAndUnknownIdsNeverSave()throws Exception{
  invalid.set(false);calls.set(0);var fixture=new MySqlChapterMemoryTest();fixture.dir=dir;
  MySqlChapterMemoryTest.Space s;com.shinianjava.memory.chapter.ChapterDigest saved;
  try(var app=open()){
   s=fixture.prepare(app);var version=fixture.adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);
   assertEquals("SUCCEEDED",service.process(s.work(),null,0,null,false).outcome());saved=service.read(s.work()).find(version.chapterId(),1);
   var evidence=saved.items().get(0).evidence().get(0);assertEquals("信使尚未回来。",evidence.quote());assertEquals(version.content().indexOf(evidence.quote()),evidence.start());assertEquals("chapter-digest-2",saved.protocol());
   var correction=app.getBean(MemoryCorrectionGenerator.class).generate(version,saved,List.of(),"保留信使未归的原文状态");assertTrue(correction.matches(version));assertEquals(saved.items(),correction.items());
   var other=fixture.prepare(app);var otherVersion=fixture.adopt(app,other,null);invalid.set(true);
   assertEquals("FAILED",service.process(other.work(),null,0,null,false).outcome());assertNull(service.read(other.work()).find(otherVersion.chapterId(),1));assertEquals(1,app.getBean(ChapterStore.class).read(other.work()).chapters().get(0).acceptedVersion());
  }
  try(var app=open()){
   var memory=app.getBean(ChapterMemoryService.class).read(s.work());assertEquals(saved,memory.chapters().get(0).digest());assertEquals(3,calls.get());
  }
 }
}
