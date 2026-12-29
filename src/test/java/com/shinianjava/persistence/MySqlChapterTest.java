package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.agent.context.WritingContextAssembler;
import com.shinianjava.application.publication.PlatformProfileCatalog;
import com.shinianjava.llm.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL", matches=".*shinian_s02_test.*")
class MySqlChapterTest {
    @TempDir Path directory;
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final AtomicReference<String> action=new AtomicReference<>("GENERATE");
    private static final AtomicInteger generations=new AtomicInteger();
    private static final AtomicReference<Runnable> duringGeneration=new AtomicReference<>(()->{});
    private static final AtomicReference<String> finishReason=new AtomicReference<>("stop");
    private static final AtomicBoolean conditional=new AtomicBoolean();
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class Models {
        @Bean @Primary ModelClient chapterTestModel(){return mock(ModelClient.class, invocation->{
            return switch(invocation.getMethod().getName()){
                case "modelName" -> "chapter-fixed-test";
                case "requestTimeoutMillis" -> 1000L;
                case "chat" -> {
                    if (invocation.<String>getArgument(0).equals(BuiltinPrompt.OUTLINE_DISCUSSION.text())) {
                        List<com.shinianjava.conversation.model.ChatMessage> messages=invocation.getArgument(1);
                        var feedback=JSON.readTree(messages.get(0).content());
                        assertTrue(feedback.path("outline").path("content").asString().contains("码头"));
                        assertTrue(feedback.path("revisedOutlineContent").asString().contains("车站"));
                        yield "修订稿把重逢地点从码头改为车站，寻找寄信人的主线保留。";
                    }
                    List<com.shinianjava.conversation.model.ChatMessage> messages=invocation.getArgument(1);
                    var input=JSON.readTree(messages.get(0).content());
                    String quote=input.path("userMessage").asString();
                    boolean revise=quote.equals("把重逢改在车站");
                    var intent=Map.of("type",revise?"REQUEST_OUTLINE_REVISION":"ACCEPT_OUTLINE",
                            "targetRef",input.path("selectedTargetRef").asString(),"evidence",List.of(Map.of(
                                    "messageRef",input.path("messageRef").asString(),"quote",quote)));
                    var result=JSON.createObjectNode();
                    result.put("schemaVersion","outline-routing-v2").put("status","UNDERSTOOD");
                    result.set("intents",JSON.valueToTree(List.of(intent)));
                    result.put("relation","SINGLE").put("revisionRequest",revise?quote:null).putNull("ambiguityCode").put("confidence",0.99);
                    yield JSON.writeValueAsString(result);
                }
                case "complete", "completeJson" -> {
                    String prompt=invocation.getArgument(0);
                    if(prompt.startsWith(BuiltinPrompt.STUDIO_DISCUSSION.text()) && prompt.contains("authorSelectedReference")) {
                        List<com.shinianjava.conversation.model.ChatMessage> messages=invocation.getArgument(1);
                        var facts=JSON.readTree(messages.get(0).content());
                        var ref=facts.path("authorSelectedReference");
                        assertEquals(1,ref.path("id").path("version").asInt());
                        assertTrue(ref.path("content").asString().contains("第1次完整正文"));
                        assertEquals(2,facts.path("displayed").path("version").asInt());
                        yield new ModelCompletion("所引用的是第一版，可以先聊开场的节奏。","stop",false);
                    }
                    if(prompt.equals(BuiltinPrompt.STUDIO_DISCUSSION.text())) {
                        List<com.shinianjava.conversation.model.ChatMessage> request=invocation.getArgument(1);
                        var facts=JSON.readTree(request.get(0).content());
                        assertEquals("CREATIVE_CLARIFICATION",facts.path("internalTask").path("kind").asString());
                        yield new ModelCompletion("他们在哪里重逢？","stop",false);
                    }
                    if(prompt.equals(BuiltinPrompt.OUTLINE_FIRST.text())) {
                        yield new ModelCompletion("# 来信\n第一章，收到信。第二章，在码头重逢。","stop",false);
                    }
                    if(prompt.equals(BuiltinPrompt.OUTLINE_REVISION.text())) {
                        yield new ModelCompletion("# 来信\n## 第一章\n- 情节：收到信\n- 情节：发现信封上的日期\n## 第二章\n- 情节：在车站重逢","stop",false);
                    }
                    if(prompt.startsWith(BuiltinPrompt.CHAPTER_GENERATE.text())){
                        List<com.shinianjava.conversation.model.ChatMessage> request=invocation.getArgument(1);
                        var generation=JSON.readTree(request.get(0).content());
                        if(action.get().equals("AUTO") && generation.path("chapterPosition").asInt()==2) {
                            assertEquals(2,generation.path("context").path("outline").path("version").asInt());
                            assertEquals("zhihu_yanxuan_female",generation.path("context").path("selection").path("profileId").asString());
                            assertEquals(2,generation.path("preceding").get(0).path("version").asInt());
                            assertFalse(generation.path("preceding").toString().contains("第1次完整正文"));
                            var ref=generation.path("authorSelectedReference");
                            assertEquals("CHAPTER",ref.path("id").path("kind").asString());
                            assertEquals(1,ref.path("id").path("version").asInt());
                            assertTrue(ref.path("content").asString().contains("第1次完整正文"));
                        }
                        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive(),"不能持有事务等待模型");
                        int number=generations.incrementAndGet();duringGeneration.get().run();
                        var result = JSON.createObjectNode().put("title","测试章").put("content","这是第"+number+"次完整正文。🌟");
                        var links = result.putArray("evidence");
                        if (number == 1) links.addObject().put("node",2).put("quote","这是第1次完整正文");
                        int node = number == 3 ? 3 : 1;
                        links.addObject().put("node",node).put("quote","这是第"+number+"次完整正文");
                        links.addObject().put("node",2).put("quote","不存在的正文原句");
                        links.addObject().put("node",99).put("quote","完整正文");
                        if (action.get().equals("AUTO")) {
                            assertEquals(3,generation.path("plotNodes").size());
                            assertEquals("在车站重逢",generation.path("plotNodes").get(2).path("text").asString());
                            if (number == 3) {
                                assertEquals(1,generation.path("preceding").get(0).path("evidence").size());
                                assertEquals(1,generation.path("preceding").get(0).path("evidence").get(0).path("node").asInt());
                            }
                        }
                        yield new ModelCompletion(result.toString(),finishReason.get(),false);
                    }
                    @SuppressWarnings("unchecked") var messages=(List<com.shinianjava.conversation.model.ChatMessage>)invocation.getArgument(1);
                    var input=JSON.readTree(messages.get(0).content());
                    String quote=messages.get(messages.size()-1).content();
                    int currentIndex=input.path("currentAuthorMessage").path("messageIndex").asInt(
                        input.path("sourceMessageIndex").asInt(input.path("currentAuthorMessageIndex").asInt(-1)));
                    if(prompt.startsWith("你是拾念短篇小说助手，判断首份大纲")) {
                        boolean first=currentIndex==0;
                        var result=JSON.createObjectNode().put("schemaVersion","creative-turn-v2")
                                .put("action",first?"ASK_DETAILS":"GENERATE_OUTLINE").put("reason","固定测试")
                                .put("reply",first?"他们在哪里重逢？":null);
                        result.putArray("evidence").addObject().put("messageIndex",currentIndex).put("quote",quote);
                        result.putArray("requirementKeys");result.putArray("requirementChanges");
                        yield new ModelCompletion(result.toString(),"stop",false);
                    }
                    if(prompt.equals(BuiltinPrompt.PLATFORM_SELECTION.text())) {
                        var result=JSON.createObjectNode().put("schemaVersion","platform-selection-v1")
                                .put("action","SELECT").put("profileId","zhihu_yanxuan_female").put("reason","已选择女频");
                        result.putArray("evidence").addObject().put("messageIndex",currentIndex).put("quote",quote);
                        yield new ModelCompletion(result.toString(),"stop",false);
                    }
                    String chosen=action.get().equals("AUTO")?switch(quote){case "开始写第一章","续写下一章"->"GENERATE";case "修改开场"->"REVISE";case "采用当前第二版","采用第二章"->"ADOPT";case "恢复第一版"->"RESTORE";case "只聊引用版本的开场"->"DISCUSS";default->"CLARIFY";}:action.get();
                    var fields=new LinkedHashMap<String,Object>();
                    if(prompt.equals(BuiltinPrompt.CHAPTER_ACTION.text())){
                        assertTrue(input.path("authorSelectedReference").isMissingNode(),"作品引用不能进入写入意图判断");
                        fields.put("action",chosen);fields.put("quote",quote);fields.put("reply",chosen.equals("DISCUSS")||chosen.equals("CLARIFY")?"先解释当前章节，等待你另行确认采用。":null);
                        fields.put("explicitAdoption",chosen.equals("ADOPT"));fields.put("hasConditions",conditional.get());
                        fields.put("hasRevisionRequest",chosen.equals("REVISE"));fields.put("restoreVersion",chosen.equals("RESTORE")?1:null);
                    }else{
                        String route=switch(quote){
                            case "把重逢改在车站","采用这版大纲" -> "OUTLINE_REVIEW";
                            case "知乎女频" -> "PLATFORM_SELECTION";
                            case "查看正式全文" -> "MANUSCRIPT";
                            default -> "CHAPTER";
                        };
                        fields.put("route",route);fields.put("quote",quote);fields.put("reply",null);
                    }
                    String response=JSON.writeValueAsString(fields);
                    yield new ModelCompletion(response,"stop",false);
                }
                default -> org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            };
        });}
    }
    private ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class,Models.class)
        .web(WebApplicationType.NONE).profiles("mysql").run("--spring.main.banner-mode=off","--logging.level.root=WARN",
            "--storage.snapshot-file="+directory.resolve("unused.json"));}
    private record Workspace(String work,String conversation){}
    private Workspace prepare(ConfigurableApplicationContext app) throws Exception {
        var work=app.getBean(WorkService.class).create("未来的来信").id();var chats=app.getBean(WorkConversationService.class);
        String conversation=chats.create(work).id();chats.addUserMessage(work,conversation,"大纲先收到信，再寻找寄信人，最后重逢。");
        var outlines=app.getBean(OutlineVersionService.class);
        chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,()->outlines.createPending(work,"第一章收到信。第二章寻找寄信人。第三章重逢。",0));outlines.accept(work,1);
        var skill=WritingContextAssembler.binding(app.getBean(PlatformProfileCatalog.class).load("zhihu_yanxuan"));
        app.getBean(WritingSnapshotService.class).selectPlatformIfUnchanged(work,outlines.getHistory(work),0,
            new PlatformSelection(work,1,"zhihu_yanxuan","zhihu_yanxuan",skill,1,0,new PlatformSelection.Source("OPTION",conversation,null,"chapter-fixture")));
        return new Workspace(work,conversation);
    }
    private JsonNode turn(ConfigurableApplicationContext app,Workspace ws,String id,String text,JsonNode display) {
        var service=app.getBean(com.shinianjava.application.studio.StudioDialogueService.class);
        var request=new LinkedHashMap<String,Object>();request.put("operationId",id);request.put("content",text);
        request.put("expectedMessageCount",app.getBean(WorkConversationService.class).getMessages(ws.work(),ws.conversation()).size());
        request.put("displayedOutlineVersion",1);request.put("displayedChapter",display);
        return JSON.valueToTree(service.turn(ws.work(),ws.conversation(),JSON.convertValue(request,com.shinianjava.application.studio.StudioTurnRequest.class)));
    }
    private JsonNode display(JsonNode library){
        var node=JSON.createObjectNode();node.put("revision",library.path("revision").asLong());
        var docs=library.path("chapters");
        if(docs.isEmpty()){node.putNull("chapterId");node.putNull("version");}
        else{var doc=docs.get(docs.size()-1);node.put("chapterId",doc.path("id").asString());
            node.put("version",doc.path("pendingVersion").isNull()?doc.path("acceptedVersion").asInt():doc.path("pendingVersion").asInt());}
        return node;
    }
    @Test void memoryReconstructsAfterRestartWithoutPromotingPendingDraftsOrLosingArchivedOriginals() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        Workspace ws; Object beforeMemory;String beforeArchive;Object formal;
        try(var app=open()) {
            ws=prepare(app);var chats=app.getBean(WorkConversationService.class);
            for(int i=0;i<20;i++)chats.addUserMessage(ws.work(),ws.conversation(),"早期讨论"+i);
            var pending=turn(app,ws,"memory-first","开始写第一章",display(JSON.createObjectNode()));
            assertEquals("COMPLETED",pending.path("outcome").asString(),pending.toString());
            var chapters=app.getBean(com.shinianjava.application.chapter.ChapterService.class);
            var contexts=app.getBean(com.shinianjava.application.publication.WritingContextService.class);
            assertTrue(com.shinianjava.agent.context.ChapterMemory.from(contexts.prepare(ws.work(),ws.conversation()),chapters.read(ws.work())).adoptedChapters().isEmpty());
            action.set("ADOPT");var adopted=turn(app,ws,"memory-adopt","采用第一章第一版",display(pending.path("chapterLibrary")));
            assertEquals("COMPLETED",adopted.path("outcome").asString(),adopted.toString());
            chats.addUserMessage(ws.work(),ws.conversation(),"回顾早期讨论，不改稿");
            var originals=chats.getMessages(ws.work(),ws.conversation());
            beforeMemory=com.shinianjava.agent.context.ConversationMemory.window(originals);
            assertTrue(((com.shinianjava.agent.context.ConversationMemory.Window)beforeMemory).archivedBeforeIndex()>0);
            var context=new com.shinianjava.agent.context.DialogueContext(app.getBean(WorkService.class).getById(ws.work()),ws.conversation(),
                    app.getBean(com.shinianjava.application.requirement.WorkRequirementService.class).getSnapshot(ws.work()),
                    app.getBean(OutlineVersionService.class).freezeReview(ws.work()),originals);
            beforeArchive=app.getBean(com.shinianjava.agent.tool.memory.ConversationHistoryTool.class).bind(context).execute("{\"beforeIndex\":2,\"limit\":2}").content();
            formal=com.shinianjava.agent.context.ChapterMemory.from(contexts.prepare(ws.work(),ws.conversation()),chapters.read(ws.work()));
        }
        try(var app=open()) {
            var originals=app.getBean(WorkConversationService.class).getMessages(ws.work(),ws.conversation());
            assertEquals(beforeMemory,com.shinianjava.agent.context.ConversationMemory.window(originals));
            var context=new com.shinianjava.agent.context.DialogueContext(app.getBean(WorkService.class).getById(ws.work()),ws.conversation(),
                    app.getBean(com.shinianjava.application.requirement.WorkRequirementService.class).getSnapshot(ws.work()),
                    app.getBean(OutlineVersionService.class).freezeReview(ws.work()),originals);
            assertEquals(beforeArchive,app.getBean(com.shinianjava.agent.tool.memory.ConversationHistoryTool.class).bind(context).execute("{\"beforeIndex\":2,\"limit\":2}").content());
            assertEquals(formal,com.shinianjava.agent.context.ChapterMemory.from(
                    app.getBean(com.shinianjava.application.publication.WritingContextService.class).prepare(ws.work(),ws.conversation()),
                    app.getBean(com.shinianjava.application.chapter.ChapterService.class).read(ws.work())));
            assertEquals(1,generations.get(),"读取和重建记忆不得调用生成模型");
        }
    }
    @Test void generationRevisionAdoptionRestorationAndNextChapterUsePersistentVersions() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        Workspace ws;JsonNode adopted;
        try(var app=open()){
            ws=prepare(app);
            var first=turn(app,ws,"chapter-first","开始写第一章",display(JSON.createObjectNode()));
            assertEquals("COMPLETED",first.path("outcome").asString(),first.toString());
            var library=first.path("chapterLibrary");assertEquals(1,library.path("chapters").size());
            assertTrue(library.path("chapters").get(0).path("acceptedVersion").isNull());
            assertEquals(2,library.path("chapters").get(0).path("versions").get(0).path("evidence").size());
            assertEquals(0,first.path("progress").path("items").get(0).path("links").size());
            action.set("REVISE");var revised=turn(app,ws,"chapter-revise","把开场写得紧张一些",display(library));
            library=revised.path("chapterLibrary");var doc=library.path("chapters").get(0);
            assertEquals(2,doc.path("versions").size());assertEquals("这是第1次完整正文。🌟",doc.path("versions").get(0).path("content").asString());
            action.set("ADOPT");adopted=turn(app,ws,"chapter-adopt","就采用当前第二版",display(library));
            assertEquals(2,adopted.path("chapterLibrary").path("chapters").get(0).path("acceptedVersion").asInt());
            assertEquals(2,generations.get(),"采用不应调用正文生成模型");
            assertEquals(2,adopted.path("progress").path("items").get(0).path("links").get(0).path("version").asInt());
            assertEquals(0,adopted.path("progress").path("items").get(1).path("links").size());
        }
        try(var app=open()){
            var service=app.getBean(com.shinianjava.application.studio.StudioDialogueService.class);
            var recovered=JSON.valueToTree(service.read(ws.work(),ws.conversation()));
            assertEquals(adopted.path("chapterLibrary"),recovered.path("chapterLibrary"));
            assertEquals(adopted,JSON.valueToTree(service.get(ws.work(),ws.conversation(),"chapter-adopt")),"重启后原ID回放历史结果");
            action.set("RESTORE");var restored=turn(app,ws,"chapter-restore","恢复第一版作为待审稿",display(recovered.path("chapterLibrary")));
            var doc=restored.path("chapterLibrary").path("chapters").get(0);
            assertEquals(2,doc.path("acceptedVersion").asInt());assertEquals(3,doc.path("pendingVersion").asInt());
            assertEquals(1,doc.path("versions").get(2).path("restoredFromVersion").asInt());assertEquals(2,generations.get());
            assertEquals(adopted.path("progress"),restored.path("progress"));
            action.set("GENERATE");var blocked=turn(app,ws,"chapter-next-too-early","续写下一章",display(restored.path("chapterLibrary")));
            assertEquals("FAILED",blocked.path("outcome").asString());assertEquals(2,generations.get());
            action.set("ADOPT");var acceptRestore=turn(app,ws,"chapter-adopt-restore","采用恢复的第三版",display(restored.path("chapterLibrary")));
            assertEquals(3,acceptRestore.path("progress").path("items").get(1).path("links").get(0).path("version").asInt());
            action.set("GENERATE");var next=turn(app,ws,"chapter-next","续写下一章",display(acceptRestore.path("chapterLibrary")));
            assertEquals(2,next.path("chapterLibrary").path("chapters").size());assertEquals(3,generations.get());
            assertFalse(java.nio.file.Files.exists(directory.resolve("unused.json")));
        }
    }
    @Test void chapterDomainCreatesDraftAndAssistantReplyTogether() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        try(var app=open()){
            var ws=prepare(app);app.getBean(WorkConversationService.class).addUserMessage(ws.work(),ws.conversation(),"开始写第一章");
            var result=app.getBean(com.shinianjava.application.chapter.ChapterService.class).execute(ws.work(),ws.conversation(),
                new com.shinianjava.application.chapter.ChapterService.Command("direct-chapter",1,new com.shinianjava.writing.chapter.ChapterModels.Display(null,null,0)));
            assertEquals(1,result.library().chapters().size());
        }
    }
    @ParameterizedTest @ValueSource(strings={"MESSAGE","REQUIREMENT","OUTLINE","PLATFORM","CHAPTER"})
    void changesDuringGenerationRejectTheLateDraft(String kind) throws Exception {
        generations.set(0);action.set("GENERATE");finishReason.set("stop");
        try(var app=open()){
            var ws=prepare(app);var chats=app.getBean(WorkConversationService.class);
            chats.addUserMessage(ws.work(),ws.conversation(),"开始写第一章");
            var store=app.getBean(com.shinianjava.writing.chapter.storage.MySqlChapterStore.class);
            duringGeneration.set(()->{
                switch(kind){
                    case "MESSAGE" -> chats.addUserMessage(ws.work(),ws.conversation(),"等等，先别保存");
                    case "REQUIREMENT" -> app.getBean(com.shinianjava.application.requirement.WorkRequirementService.class).confirm(ws.work(),"ending","温暖",ws.conversation(),0);
                    case "OUTLINE" -> chats.commitIfMessagesUnchanged(ws.work(),ws.conversation(),chats.getMessages(ws.work(),ws.conversation()),0,
                        ()->app.getBean(OutlineVersionService.class).createPending(ws.work(),"新的待审大纲",0));
                    case "PLATFORM" -> {
                        var snapshots=app.getBean(WritingSnapshotService.class);var old=snapshots.getCurrentPlatformSelection(ws.work());
                        try{snapshots.selectPlatformIfUnchanged(ws.work(),app.getBean(OutlineVersionService.class).getHistory(ws.work()),1,
                            new PlatformSelection(ws.work(),2,old.platformId(),old.profileId(),old.skill(),1,0,new PlatformSelection.Source("OPTION",ws.conversation(),null,"new-platform")));}
                        catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
                    }
                    case "CHAPTER" -> store.append(ws.work(),store.read(ws.work()),null,ws.conversation(),1,"GENERATE","另一份已保存稿","不能被晚到结果覆盖",
                        new com.shinianjava.writing.chapter.ChapterModels.Basis(1,0,1,List.of()),null,null);
                }
            });
            assertThrows(RuntimeException.class,()->app.getBean(com.shinianjava.application.chapter.ChapterService.class).execute(ws.work(),ws.conversation(),
                new com.shinianjava.application.chapter.ChapterService.Command("late-draft",1,new com.shinianjava.writing.chapter.ChapterModels.Display(null,null,0))));
            assertEquals(kind.equals("CHAPTER")?1:0,store.read(ws.work()).chapters().size());
            if(kind.equals("CHAPTER"))assertEquals("不能被晚到结果覆盖",store.read(ws.work()).chapters().get(0).versions().get(0).content());
            assertTrue(chats.getMessages(ws.work(),ws.conversation()).stream().noneMatch(m->m.role().equals("assistant")),"未追加过时的成功回复");
        }finally{duringGeneration.set(()->{});}
    }
    @Test void truncatedOutputCanBeRetriedWithNewIdAndSuccessfulSourceOnlyRunsOnce() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("length");
        try(var app=open()){
            var ws=prepare(app);var chats=app.getBean(WorkConversationService.class);chats.addUserMessage(ws.work(),ws.conversation(),"开始第一章");
            var service=app.getBean(com.shinianjava.application.chapter.ChapterService.class);
            var display=new com.shinianjava.writing.chapter.ChapterModels.Display(null,null,0);
            var original=new com.shinianjava.application.chapter.ChapterService.Command("truncated",1,display);
            var failure=assertThrows(ModelCallException.class,()->service.execute(ws.work(),ws.conversation(),original));
            assertEquals(ModelCallException.FailureCode.OUTPUT_TRUNCATED,failure.failureCode());assertTrue(service.read(ws.work()).chapters().isEmpty());
            finishReason.set("stop");assertThrows(RuntimeException.class,()->service.execute(ws.work(),ws.conversation(),original));assertEquals(1,generations.get());
            var success=service.execute(ws.work(),ws.conversation(),new com.shinianjava.application.chapter.ChapterService.Command("retry-new",1,display));
            var alias=service.execute(ws.work(),ws.conversation(),new com.shinianjava.application.chapter.ChapterService.Command("retry-alias",1,display));
            assertEquals(success,alias);assertEquals(2,generations.get());assertEquals(3,chats.getMessages(ws.work(),ws.conversation()).size());
            assertEquals(1,service.read(ws.work()).chapters().get(0).versions().size());
        }finally{finishReason.set("stop");}
    }
    @Test void sqlFailureRollsBackVersionPointerReplyAndDomainReceipt() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        try(var app=open()){
            var ws=prepare(app);var chats=app.getBean(WorkConversationService.class);chats.addUserMessage(ws.work(),ws.conversation(),"开始第一章");
            var store=app.getBean(com.shinianjava.writing.chapter.storage.MySqlChapterStore.class);
            var journal=app.getBean(com.shinianjava.application.persistence.MySqlOperationJournal.class);
            var boundary=app.getBean(com.shinianjava.application.persistence.MySqlCommitBoundary.class);
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->journal.execute("CHAPTER",ws.work(),ws.conversation(),"broken-commit",Map.of("test",true),1,
                com.shinianjava.application.chapter.ChapterService.Result.class,()->boundary.inWork(ws.work(),()->{
                    store.append(ws.work(),store.read(ws.work()),null,ws.conversation(),1,"GENERATE","未提交","不应保存",
                        new com.shinianjava.writing.chapter.ChapterModels.Basis(1,0,1,List.of()),null,null);
                    chats.addAssistantMessage(ws.work(),ws.conversation(),2,"不应保存的成功回复");
                    journal.checkpoint(new com.shinianjava.application.chapter.ChapterService.Result("COMPLETED",store.read(ws.work()),"未提交"));
                    app.getBean(com.shinianjava.application.persistence.WorkflowMapper.class).workflow(ws.work(),ws.conversation(),"{}",UUID.randomUUID().toString(),null,null);
                    return null;
                })));
            assertTrue(store.read(ws.work()).chapters().isEmpty());assertEquals(0,store.read(ws.work()).revision());assertEquals(2,chats.getMessages(ws.work(),ws.conversation()).size());
            assertThrows(RuntimeException.class,()->journal.read("CHAPTER",ws.work(),ws.conversation(),"broken-commit",com.shinianjava.application.chapter.ChapterService.Result.class));
        }
    }
    @Test void chapterWorkflowRunsThroughTheConversationBrowser() throws Exception {
        generations.set(0);action.set("AUTO");duringGeneration.set(()->{});finishReason.set("stop");
        try(var app=new SpringApplicationBuilder(ShinianJavaApplication.class,Models.class).profiles("mysql")
                .run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=WARN",
                    "--storage.snapshot-file="+directory.resolve("browser-unused.json"))){
            int port=((WebServerApplicationContext)app).getWebServer().getPort();
            Path output=Path.of("target/chapter-browser").toAbsolutePath();java.nio.file.Files.createDirectories(output);
            var process=new ProcessBuilder("node","src/test/resources/chapter-browser.mjs","http://127.0.0.1:"+port,output.toString())
                .redirectErrorStream(true).redirectOutput(output.resolve("run.log").toFile()).start();
            if(!process.waitFor(50,java.util.concurrent.TimeUnit.SECONDS)){process.destroyForcibly();fail("Chrome章节验收超时");}
            assertEquals(0,process.exitValue(),java.nio.file.Files.readString(output.resolve("run.log")));
            assertEquals(3,generations.get(),"生成／修改／下一章各一次，采用和恢复不调用正文生成");
        }finally{action.set("GENERATE");}
    }
    @Test void conditionalApprovalOnlyAsksAndDoesNotAdoptOrGenerateAnotherDraft() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        try(var app=open()){
            var ws=prepare(app);var generated=turn(app,ws,"initial-pending","写第一章",display(JSON.createObjectNode()));
            var before=generated.path("chapterLibrary");conditional.set(true);action.set("ADOPT");
            var answer=turn(app,ws,"conditional-approval","可以采用，但先改开场",display(before));
            assertEquals("COMPLETED",answer.path("outcome").asString());assertEquals(before,answer.path("chapterLibrary"));assertEquals(1,generations.get());
            assertTrue(answer.path("messages").get(answer.path("messages").size()-1).path("content").asString().contains("先明确一项"));
        }finally{conditional.set(false);}
    }
    @Test void concurrentAliasDoesNotHoldSqlTransactionOrStartSecondGeneration() throws Exception {
        generations.set(0);action.set("GENERATE");finishReason.set("stop");
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var workers=java.util.concurrent.Executors.newSingleThreadExecutor();
        try(var app=open()){
            var ws=prepare(app);app.getBean(WorkConversationService.class).addUserMessage(ws.work(),ws.conversation(),"写第一章");
            var service=app.getBean(com.shinianjava.application.chapter.ChapterService.class);
            var display=new com.shinianjava.writing.chapter.ChapterModels.Display(null,null,0);
            duringGeneration.set(()->{entered.countDown();try{assertTrue(release.await(10,java.util.concurrent.TimeUnit.SECONDS));}catch(InterruptedException e){Thread.currentThread().interrupt();throw new RuntimeException(e);}});
            var result=workers.submit(()->service.execute(ws.work(),ws.conversation(),new com.shinianjava.application.chapter.ChapterService.Command("slow-first",1,display)));
            try{
                assertTrue(entered.await(10,java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(0,service.read(ws.work()).revision(),"慢模型期间仍可读取正文，不持有业务行锁");
                assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.execute(ws.work(),ws.conversation(),new com.shinianjava.application.chapter.ChapterService.Command("slow-alias",1,display)));
            }finally{release.countDown();}
            assertEquals(1,result.get(10,java.util.concurrent.TimeUnit.SECONDS).library().chapters().size());assertEquals(1,generations.get());
            assertEquals(3,app.getBean(WorkConversationService.class).getMessages(ws.work(),ws.conversation()).size());
        }finally{release.countDown();workers.shutdownNow();duringGeneration.set(()->{});}
    }
    @Test void conditionalDiscussionExplainsAndStillWaitsForSeparateApproval() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        try(var app=open()){
            var ws=prepare(app);var first=turn(app,ws,"discuss-first","写第一章",display(JSON.createObjectNode()));
            conditional.set(true);action.set("DISCUSS");
            var explained=turn(app,ws,"discuss-conditional","如果解释能说服我再采用，先解释人物为什么这么做",display(first.path("chapterLibrary")));
            assertEquals(first.path("chapterLibrary"),explained.path("chapterLibrary"));
            assertEquals("先解释当前章节，等待你另行确认采用。",explained.path("messages").get(explained.path("messages").size()-1).path("content").asString());
            assertEquals(1,generations.get());
        }finally{conditional.set(false);}
    }
    @Test void newWorkHasAnEmptyPersistentChapterLibrary() throws Exception {
        try(var app=new SpringApplicationBuilder(ShinianJavaApplication.class).profiles("mysql")
                .run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off",
                     "--logging.level.root=WARN","--storage.snapshot-file="+directory.resolve("legacy.json"))) {
            String work=app.getBean(WorkService.class).create("章节目录验收").id();
            int port=((WebServerApplicationContext)app).getWebServer().getPort();
            var response=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/works/"+work+"/chapters")).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,response.statusCode(),"作品章节目录应能从数据库读取，新作品返回空目录");
            assertEquals("[]",response.body());
            assertFalse(java.nio.file.Files.exists(directory.resolve("legacy.json")));
        }
    }
    @Test void directAdoptPromotesPendingChapterWithoutCallingModel() throws Exception {
        generations.set(0);action.set("GENERATE");duringGeneration.set(()->{});finishReason.set("stop");
        try(var app=open()){
            var ws=prepare(app);
            var first=turn(app,ws,"adopt-direct-first","开始写第一章",display(JSON.createObjectNode()));
            assertEquals("COMPLETED",first.path("outcome").asString(),first.toString());
            var doc=first.path("chapterLibrary").path("chapters").get(0);
            assertTrue(doc.path("acceptedVersion").isNull());
            int version=doc.path("pendingVersion").asInt();
            var chapters=app.getBean(com.shinianjava.application.chapter.ChapterService.class);
            int generatedBefore=generations.get();
            var result=chapters.adopt(ws.work(),ws.conversation(),doc.path("id").asString(),version,"adopt-direct-op");
            assertEquals("COMPLETED",result.outcome(),String.valueOf(result.reply()));
            var after=chapters.read(ws.work()).chapters().get(0);
            assertEquals(Integer.valueOf(version),after.acceptedVersion());
            assertNull(after.pendingVersion());
            assertEquals(generatedBefore,generations.get(),"直接采用不应调用正文生成模型");
        }
    }
}
