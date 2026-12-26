package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.host.*;
import com.shinianjava.application.host.HostModels.*;
import com.shinianjava.application.studio.StudioDialogueService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.llm.ModelClient;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import java.net.URI;
import java.net.http.*;
import tools.jackson.databind.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test.*")
class MySqlHostTest {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class NoModel {
        @Bean @Primary ModelClient noHostModel(){return mock(ModelClient.class);}
    }
    ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class,NoModel.class)
        .web(WebApplicationType.NONE).profiles("mysql").run("--agent.host.enabled=true","--spring.main.banner-mode=off","--logging.level.root=WARN",
                "--storage.snapshot-file="+directory.resolve("unused.json"));}
    Context create(ConfigurableApplicationContext app){
        var work=app.getBean(WorkService.class).create("邮递员收到明日的信").id();
        var conversation=app.getBean(WorkConversationService.class).create(work).id();
        return app.getBean(HostWritingService.class).read(work,conversation);
    }
    Command command(Context c,Action action,String author,String content,String title,String chapter,Integer version){
        return new Command(java.util.UUID.randomUUID().toString(),c.basis(),action,author,content,title,chapter,version,null,null,null,null);
    }
    Context send(HostWritingService service,Context c,Command command){
        assertEquals("COMPLETED",service.execute(c.basis().workId(),c.basis().conversationId(),command).outcome());
        return service.read(c.basis().workId(),c.basis().conversationId());
    }
    Context ready(ConfigurableApplicationContext app){
        var s=app.getBean(HostWritingService.class);var c=create(app);
        c=send(s,c,command(c,Action.OUTLINE_DRAFT,"先给我大纲","第一章\n- 情节：收到信\n第二章\n- 情节：站台重逢",null,null,null));
        c=send(s,c,command(c,Action.OUTLINE_ADOPT,"采用大纲第一版",null,null,null,1));
        return send(s,c,new Command("platform-"+java.util.UUID.randomUUID(),c.basis(),Action.PLATFORM_SELECT,
                "知乎通用",null,null,null,null,"zhihu_yanxuan",null,null,null));
    }
    @Test void hostWritesRevisesAdoptsContinuesAndRecoversWithoutCallingAModel(){
        Command last;Receipt receipt;String work,conversation;Context saved;
        try(var app=open()){
            var service=app.getBean(HostWritingService.class);var c=ready(app);work=c.basis().workId();conversation=c.basis().conversationId();
            assertNotNull(c.skill());
            c=send(service,c,command(c,Action.DISCUSS,"为什么用车站？","车站能让重逢和离别形成呼应，你也可以选码头。",null,null,null));
            assertTrue(c.chapters().chapters().isEmpty());
            c=send(service,c,new Command("first-"+work,c.basis(),Action.CHAPTER_DRAFT,"写第一章", "邮递员翻开信封。", "来信",null,null,
                    null,null,null,List.of(new com.shinianjava.writing.chapter.PlotPlan.Evidence(1,"邮递员翻开信封"))));
            var doc=c.chapters().chapters().get(0);assertNull(doc.acceptedVersion());
            c=send(service,c,command(c,Action.CHAPTER_DRAFT,"让开场更紧张","信封在他的手里微微发抖。","来信",doc.id(),1));
            c=send(service,c,command(c,Action.CHAPTER_ADOPT,"采用第一章第二版",null,null,doc.id(),2));
            c=send(service,c,command(c,Action.CHAPTER_DRAFT,"续写第二章","她站在站台尽头。","站台",null,null));
            var next=c.chapters().chapters().get(1);assertEquals(2,next.target().basis().preceding().get(0).version());
            last=command(c,Action.CHAPTER_ADOPT,"采用第二章第一版",null,null,next.id(),1);
            receipt=service.execute(work,conversation,last);
            assertEquals(receipt,service.execute(work,conversation,last));
            saved=service.read(work,conversation);
            assertEquals(2,saved.chapters().chapters().size());
            var changedPayload=new Command(last.operationId(),last.expected(),Action.CHAPTER_ADOPT,
                    "另一条不同的作者原话",null,null,last.chapterId(),last.version(),null,null,null,null);
            assertEquals(409,assertThrows(ResponseStatusException.class,()->service.execute(work,conversation,changedPayload)).getStatusCode().value());
            assertEquals(saved,service.read(work,conversation));
            verifyNoInteractions(app.getBean(ModelClient.class));
        }
        try(var app=open()){
            var s=app.getBean(HostWritingService.class);var c=s.read(work,conversation);
            assertEquals(saved,c);assertEquals(receipt,s.execute(work,conversation,last));
            c=send(s,c,command(c,Action.CHAPTER_RESTORE,"恢复第一章的第一版供审阅",null,null,c.chapters().chapters().get(0).id(),1));
            var first=c.chapters().chapters().get(0);assertEquals(2,first.acceptedVersion());assertEquals(3,first.pendingVersion());
            assertEquals(1,first.target().restoredFromVersion());
            assertEquals(1,first.target().evidence().size());
            var ui=app.getBean(StudioDialogueService.class).read(work,conversation);
            assertEquals(c.messages(),ui.messages());assertEquals(c.chapters(),ui.chapterLibrary());
            verifyNoInteractions(app.getBean(ModelClient.class));
        }
    }
    @Test void staleOrCrossWorkBasisCannotAppendMessagesOrDrafts(){
        try(var app=open()){
            var s=app.getBean(HostWritingService.class);var original=create(app);var other=create(app);
            var stale=command(original,Action.OUTLINE_DRAFT,"给我大纲","- 情节：收到信",null,null,null);
            var c=send(s,original,command(original,Action.DISCUSS,"先谈细节","我们先确定寄信人。",null,null,null));
            assertEquals(409,assertThrows(ResponseStatusException.class,()->s.execute(original.basis().workId(),original.basis().conversationId(),stale)).getStatusCode().value());
            assertEquals(c,s.read(c.basis().workId(),c.basis().conversationId()));
            assertEquals(409,assertThrows(ResponseStatusException.class,()->s.execute(other.basis().workId(),other.basis().conversationId(),stale)).getStatusCode().value());
            assertEquals(other,s.read(other.basis().workId(),other.basis().conversationId()));
            verifyNoInteractions(app.getBean(ModelClient.class));
        }
    }
    @Test void invalidEvidenceAndChangedRequirementsRollbackTheWholeSubmission(){
        try(var app=open()){
            var s=app.getBean(HostWritingService.class);var c=ready(app);
            var bad=new Command("bad-evidence",c.basis(),Action.CHAPTER_DRAFT,"写第一章","邮递员翻开信封。","来信",null,null,
                    null,null,null,List.of(new com.shinianjava.writing.chapter.PlotPlan.Evidence(1,"正文中没有的内容")));
            var work=c.basis().workId();var conv=c.basis().conversationId();
            assertEquals(400,assertThrows(ResponseStatusException.class,()->s.execute(work,conv,bad)).getStatusCode().value());
            assertEquals(c,s.read(work,conv));
            c=send(s,c,command(c,Action.CHAPTER_DRAFT,"写第一章","他翻开了信。","来信",null,null));
            var doc=c.chapters().chapters().get(0);
            c=send(s,c,new Command("requirements",c.basis(),Action.REQUIREMENT_SET,"结局改为悲剧",null,null,null,null,null,"ending","悲剧",null));
            assertEquals("悲剧",c.requirements().requirements().get(0).value());
            var adoption=command(c,Action.CHAPTER_ADOPT,"采用当前第一版",null,null,doc.id(),1);
            var expected=c;
            assertEquals(409,assertThrows(ResponseStatusException.class,()->s.execute(work,conv,adoption)).getStatusCode().value());
            assertEquals(expected,s.read(work,conv));verifyNoInteractions(app.getBean(ModelClient.class));
        }
    }
    @Test void parallelCommandsCannotBothCommitAgainstTheSameBasis()throws Exception{
        var pool=Executors.newFixedThreadPool(2);
        try(var app=open()){
            var s=app.getBean(HostWritingService.class);var c=create(app);
            var gate=new CountDownLatch(1);
            Callable<Integer> write=()->{gate.await();try{s.execute(c.basis().workId(),c.basis().conversationId(),
                    command(c,Action.OUTLINE_DRAFT,"写个大纲","- 情节：收到信",null,null,null));return 200;}
                catch(ResponseStatusException e){return e.getStatusCode().value();}};
            var a=pool.submit(write);var b=pool.submit(write);gate.countDown();
            assertEquals(List.of(200,409),java.util.stream.Stream.of(a.get(),b.get()).sorted().toList());
            var actual=s.read(c.basis().workId(),c.basis().conversationId());assertEquals(1,actual.outlines().size());assertEquals(2,actual.messages().size());
        }finally{pool.shutdownNow();}
    }
    @Test void browserReadsAndHostWritesDoNotInvertMemoryAndDatabaseLocks()throws Exception{
        var pool=Executors.newFixedThreadPool(2);
        try(var app=open()){
            var service=app.getBean(HostWritingService.class);var c=ready(app);
            String work=c.basis().workId(),conversation=c.basis().conversationId();
            var gate=new CountDownLatch(1);
            var reader=pool.submit(()->{
                gate.await();
                for(int i=0;i<60;i++){
                    app.getBean(StudioDialogueService.class).read(work,conversation);
                    app.getBean(WorkConversationService.class).listForWork(work);
                    app.getBean(com.shinianjava.application.requirement.WorkRequirementService.class).decisionHistory(work,"ending",0,10);
                }
                return true;
            });
            var writer=pool.submit(()->{
                gate.await();
                for(int i=0;i<20;i++){
                    var before=service.read(work,conversation);
                    service.execute(work,conversation,command(before,Action.DISCUSS,"讨论第"+i+"个细节","我们继续讨论。",null,null,null));
                }
                return true;
            });
            gate.countDown();assertTrue(reader.get(20,TimeUnit.SECONDS));assertTrue(writer.get(20,TimeUnit.SECONDS));
            assertEquals(c.messages().size()+40,service.read(work,conversation).messages().size());
            verifyNoInteractions(app.getBean(ModelClient.class));
        }finally{pool.shutdownNow();}
    }
    @Test void defaultStudioDoesNotExposeExternalHostCommands()throws Exception{
        try(var app=new SpringApplicationBuilder(ShinianJavaApplication.class,NoModel.class).profiles("mysql")
                .run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=WARN",
                        "--storage.snapshot-file="+directory.resolve("disabled-host.json"))){
            assertTrue(app.getBeansOfType(HostWritingService.class).isEmpty());
            assertTrue(app.getBeansOfType(HostWritingController.class).isEmpty());
            var work=app.getBean(WorkService.class).create("虚构验收：重返对话").id();
            var conversation=app.getBean(WorkConversationService.class).create(work).id();
            int port=((WebServerApplicationContext)app).getWebServer().getPort();
            var path="http://127.0.0.1:"+port+"/works/"+work+"/conversations/"+conversation;
            var client=HttpClient.newHttpClient();
            assertEquals(404,client.send(HttpRequest.newBuilder(URI.create(path+"/host/commands"))
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(200,client.send(HttpRequest.newBuilder(URI.create(path+"/dialogue")).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
            verifyNoInteractions(app.getBean(ModelClient.class));
        }
    }
    @Test void localHttpAndPythonBridgeUpdateTheBrowserWithoutInference()throws Exception{
        try(var app=new SpringApplicationBuilder(ShinianJavaApplication.class,NoModel.class).profiles("mysql")
                .run("--agent.host.enabled=true","--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=WARN",
                        "--storage.snapshot-file="+directory.resolve("browser-unused.json"))){
            int port=((WebServerApplicationContext)app).getWebServer().getPort();
            String origin="http://127.0.0.1:"+port;
            var c=create(app);String path="/works/"+c.basis().workId()+"/conversations/"+c.basis().conversationId()+"/host/commands";
            var client=HttpClient.newHttpClient();
            var request=command(c,Action.DISCUSS,"你好","你好，我们可以先聊设定。",null,null,null);
            String body=json.writeValueAsString(request);
            assertEquals(403,client.send(HttpRequest.newBuilder(URI.create(origin+path)).header("Origin","http://untrusted.example")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(400,client.send(HttpRequest.newBuilder(URI.create(origin+path))
                    .POST(HttpRequest.BodyPublishers.ofString(body.substring(0,body.length()-1)+",\"unknown\":1}")).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(400,client.send(HttpRequest.newBuilder(URI.create(origin+path))
                    .POST(HttpRequest.BodyPublishers.ofString(body+body)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
            var process=new ProcessBuilder("node","src/test/resources/host-browser.mjs",origin,directory.toString(),c.basis().workId(),c.basis().conversationId())
                    .redirectErrorStream(true).redirectOutput(directory.resolve("host-browser.log").toFile()).start();
            if(!process.waitFor(60,TimeUnit.SECONDS)){process.destroyForcibly();fail("Host browser timed out");}
            assertEquals(0,process.exitValue(),java.nio.file.Files.readString(directory.resolve("host-browser.log")));
            verifyNoInteractions(app.getBean(ModelClient.class));
            var out=Path.of("target/host-browser");java.nio.file.Files.createDirectories(out);
            java.nio.file.Files.copy(directory.resolve("host-browser.log"),out.resolve("run.log"),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            java.nio.file.Files.copy(directory.resolve("host-workflow.png"),out.resolve("host-workflow.png"),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
