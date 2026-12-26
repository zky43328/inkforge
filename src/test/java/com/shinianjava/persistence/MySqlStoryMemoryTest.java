package com.shinianjava.persistence;
import com.shinianjava.application.memory.ChapterMemoryService;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m(?:[34]|4b)_1225.*")
class MySqlStoryMemoryTest {
 @TempDir Path dir;
 MySqlChapterMemoryTest fixture=new MySqlChapterMemoryTest();
 static final String ID="00000000-0000-0000-0000-000000000001";
 @BeforeEach void setup(){fixture.dir=dir;fixture.reset();}
 ChapterDigest withPerson(Version source){var e=new ChapterDigest.Evidence(0,4,source.content().substring(0,4));return new ChapterDigest(source.workId(),source.chapterId(),source.version(),source.basis(),ChapterDigest.hash(source),ChapterDigest.PROTOCOL,"fixed",List.of(),
  new StoryDelta(List.of(new StoryDelta.Character(ID,"守将",List.of(),List.of(e))),List.of(new StoryDelta.Fact(StoryDelta.Kind.STATE,ID,"位置",null,"城门",StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,null,List.of(e)))));}
 @Test void adoptedPrefixProjectsAndRestartRestoresWithoutModelCalls(){
  MySqlChapterMemoryTest.Space space;
  try(var app=fixture.open()){
   space=fixture.prepare(app);var v=fixture.adopt(app,space,null);MySqlChapterMemoryTest.output.set(this::withPerson);
   var memory=app.getBean(ChapterMemoryService.class);assertEquals("PARTIAL",memory.story(space.work()).availability());
   memory.process(space.work(),null,0,null,false);assertEquals("READY",memory.story(space.work()).availability());assertEquals(ID,memory.story(space.work()).characters().get(0).id());
   fixture.append(app,space,v.chapterId());assertEquals(1,memory.story(space.work()).current().size());
  }
  try(var app=fixture.open()){
   assertEquals("READY",app.getBean(ChapterMemoryService.class).story(space.work()).availability());assertEquals(1,MySqlChapterMemoryTest.calls.get());
  }
 }
 @Test void earlierGapBlocksLaterExtractionAndCatalogIsScoped(){try(var app=fixture.open()){
  var s=fixture.prepare(app);var first=fixture.adopt(app,s,null);var second=fixture.adopt(app,s,null);var service=app.getBean(ChapterMemoryService.class);
  assertFalse(service.process(s.work(),second.chapterId(),1,null,false).started());assertEquals(0,MySqlChapterMemoryTest.calls.get());
  MySqlChapterMemoryTest.output.set(this::withPerson);service.process(s.work(),first.chapterId(),1,null,false);
  service.process(s.work(),second.chapterId(),1,null,false);assertEquals(ID,MySqlChapterMemoryTest.seenCatalog.get().get(0).id());
  var other=fixture.prepare(app);fixture.adopt(app,other,null);service.process(other.work(),null,0,null,false);
  assertTrue(MySqlChapterMemoryTest.seenCatalog.get().isEmpty());
 }}
 @Test void oldChapterChangeRemovesItsProjectionAndDescendants(){try(var app=fixture.open()){
  var s=fixture.prepare(app);var first=fixture.adopt(app,s,null);MySqlChapterMemoryTest.output.set(this::withPerson);var service=app.getBean(ChapterMemoryService.class);
  service.process(s.work(),null,0,null,false);fixture.adopt(app,s,null);service.process(s.work(),null,0,null,false);
  assertEquals(2,service.story(s.work()).covered().size());fixture.adopt(app,s,first.chapterId());
  assertEquals("PARTIAL",service.story(s.work()).availability());assertTrue(service.story(s.work()).characters().isEmpty());assertEquals(2,service.story(s.work()).missing().size());
  service.process(s.work(),null,0,null,false);assertEquals(ID,MySqlChapterMemoryTest.seenCatalog.get().get(0).id());
 }} @Test void legacyV1JsonIsRetainedWhileV2RegistersSeparately(){try(var app=fixture.open()){
  var s=fixture.prepare(app);var v=fixture.adopt(app,s,null);
  var legacy=new ChapterDigest(s.work(),v.chapterId(),v.version(),v.basis(),ChapterDigest.hash(v),ChapterDigest.LEGACY_PROTOCOL,"fixed-v1",MySqlChapterMemoryTest.digest(v).items());
  var mapper=app.getBean(com.shinianjava.memory.chapter.storage.ChapterMemoryMapper.class);
  app.getBean(com.shinianjava.application.persistence.WorkCommitBoundary.class).inWork(s.work(),()->{
   mapper.enqueue(new com.shinianjava.memory.chapter.storage.ChapterMemoryMapper.Row(s.work(),v.chapterId(),1,ChapterDigest.LEGACY_PROTOCOL,1,ChapterDigest.hash(v),"PENDING",0,null,null,null));return null;});
  var raw=new tools.jackson.databind.ObjectMapper().writeValueAsString(legacy).replace(",\"story\":null","");
  var jdbc=new org.springframework.jdbc.core.JdbcTemplate(app.getBean(javax.sql.DataSource.class));
  jdbc.update("UPDATE chapter_memory_tasks SET state='SUCCEEDED',digest_json=? WHERE work_id=? AND protocol=?",raw,s.work(),ChapterDigest.LEGACY_PROTOCOL);
  var tasks=app.getBean(ChapterMemoryStore.class).list(s.work());assertEquals(2,tasks.size());assertTrue(tasks.stream().anyMatch(t->t.protocol().equals(ChapterDigest.LEGACY_PROTOCOL)&&t.digest()!=null));
  var service=app.getBean(ChapterMemoryService.class);assertEquals("PARTIAL",service.story(s.work()).availability());assertEquals(0,MySqlChapterMemoryTest.calls.get());
  assertEquals(ChapterDigest.LEGACY_PROTOCOL,service.read(s.work()).find(v.chapterId(),1).protocol(),"未完成新提取时仍可读取合法旧摘要");
  service.process(s.work(),null,0,null,false);assertEquals("READY",service.story(s.work()).availability());assertEquals(2,app.getBean(ChapterMemoryStore.class).list(s.work()).size());
 }}
 @Test void httpAuthorAndCharacterViewsHaveDifferentVisibilityAndCrossWorkIsRejected() throws Exception {
  try(var app=new org.springframework.boot.builder.SpringApplicationBuilder(com.shinianjava.ShinianJavaApplication.class,MySqlChapterMemoryTest.Fixed.class)
   .web(org.springframework.boot.WebApplicationType.SERVLET).profiles("mysql").run("--server.port=0","--spring.main.banner-mode=off","--logging.level.root=WARN",
    "--agent.memory.chapter.enabled=true","--storage.snapshot-file="+dir.resolve("unused.json"))){
   var s=fixture.prepare(app);fixture.adopt(app,s,null);MySqlChapterMemoryTest.output.set(this::withPerson);app.getBean(ChapterMemoryService.class).process(s.work(),null,0,null,false);
   int port=((org.springframework.boot.web.server.context.WebServerApplicationContext)app).getWebServer().getPort();
   String base="http://127.0.0.1:"+port+"/works/";var client=java.net.http.HttpClient.newHttpClient();
   var author=client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+s.work()+"/story-memory")).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
   assertEquals(200,author.statusCode());assertTrue(author.body().contains("城门"));assertTrue(author.body().contains("evidence"));
   var character=client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+s.work()+"/story-memory/characters/"+ID)).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
   assertEquals(200,character.statusCode());assertFalse(character.body().contains("城门"));assertFalse(character.body().contains("evidence"));
   var other=fixture.prepare(app);
   assertEquals(404,client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+other.work()+"/story-memory/characters/"+ID)).GET().build(),java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
   assertEquals(400,client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+s.work()+"/story-memory/characters/bad")).GET().build(),java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
  }
 }

}
