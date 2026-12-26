package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.generation.*;
import com.shinianjava.application.requirement.*;
import com.shinianjava.application.requirement.change.*;
import com.shinianjava.application.studio.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.outline.*;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.llm.ModelCallException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test.*")
class MySqlWorkflowTest {
    @TempDir Path directory;
    static String mode;
    static final AtomicInteger discussionCalls = new AtomicInteger();
    static AtomicInteger confirmations=new AtomicInteger(),generations=new AtomicInteger();
    ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class,Fakes.class)
            .profiles("mysql").web(WebApplicationType.NONE).properties("spring.main.banner-mode=off","logging.level.root=WARN")
            .run("--storage.snapshot-file="+directory.resolve("legacy.json"));}
    @BeforeEach void reset(){mode="PROPOSE";confirmations.set(0);generations.set(0);discussionCalls.set(0);}

    @Test void waitingQuestionAndSavedConfirmationContinueAfterTwoRestartsWithoutConfirmingAgain(){
        String work,conversation;
        try(var app=open()){
            work=app.getBean(WorkService.class).create("寻找未来的亲人").id();
            var chats=app.getBean(WorkConversationService.class);conversation=chats.create(work).id();
            chats.addUserMessage(work,conversation,"温暖结局");app.getBean(WorkRequirementService.class).confirm(work,"ending","温暖",conversation,0);
            var result=app.getBean(StudioDialogueService.class).turn(work,conversation,new StudioTurnRequest("propose","改成悲剧",1,null));
            assertEquals("CONFIRM_REQUIREMENT",result.stage());assertEquals(3,result.messages().size());
        }
        mode="FAIL_GENERATION";
        try(var app=open()){
            var studio=app.getBean(StudioDialogueService.class);
            assertEquals("CONFIRM_REQUIREMENT",studio.read(work,conversation).stage());
            var result=studio.turn(work,conversation,new StudioTurnRequest("yes","是",3,null));
            assertEquals("PARTIAL",result.outcome());assertTrue(result.canContinue());
            assertEquals(2,app.getBean(WorkRequirementService.class).getSnapshot(work).version());
            assertEquals("温暖",app.getBean(com.shinianjava.writing.requirement.storage.RequirementMapper.class).items(work,1).get(0).value(),"当前要求变更后原快照仍须保留");
        }
        mode="GENERATE";
        try(var app=open()){
            var studio=app.getBean(StudioDialogueService.class);assertTrue(studio.read(work,conversation).canContinue());
            var continued=studio.continueSaved(work,conversation,"resume");
            assertEquals("COMPLETED",continued.outcome());assertEquals(1,continued.outlines().size());assertFalse(continued.canContinue());
            assertEquals("悲剧",app.getBean(WorkRequirementService.class).getRequirements(work).get(0).value());
            assertEquals(2,app.getBean(WorkRequirementService.class).getSnapshot(work).version());
            assertEquals("PARTIAL",studio.turn(work,conversation,new StudioTurnRequest("yes","是",3,null)).outcome());
            assertEquals(1,confirmations.get(),"已经保存的确认不能再次请求模型或再次增加要求版本");
            assertEquals(2,generations.get(),"一次失败，一次显式续办；原标识回放不再生成");
        }
        try(var app=open()){
            var studio=app.getBean(StudioDialogueService.class);
            var requirements = app.getBean(WorkRequirementService.class);
            var history = requirements.decisionHistory(work, "ending", Long.MAX_VALUE, 10);
            assertEquals(List.of(2L, 1L), history.stream().map(change -> change.version()).toList());
            var change = history.get(0);
            assertEquals("温暖", change.previousValue());
            assertEquals("悲剧", change.value());
            assertEquals("改成悲剧", change.proposal().text());
            assertEquals("是", change.confirmation().text());
            assertEquals(conversation, change.proposal().sourceId());
            assertEquals(2, change.version());
            assertEquals(List.of(history.get(1)), requirements.decisionHistory(work, "ending", 1, 10));
            assertFalse(studio.read(work,conversation).canContinue());assertEquals("COMPLETED",studio.get(work,conversation,"resume").outcome());
        }
    }

    @Test void outlineClarificationCanBeAnsweredAfterRestartAndRevisionKeepsHistory(){
        String work,conversation;
        mode="UNCLEAR";
        try(var app=open()){
            work=app.getBean(WorkService.class).create("未来信件").id();var chats=app.getBean(WorkConversationService.class);conversation=chats.create(work).id();
            chats.addUserMessage(work,conversation,"开始");var outlines=app.getBean(OutlineVersionService.class);
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,()->outlines.createPending(work,"温暖大纲",0));
            var result=app.getBean(StudioDialogueService.class).turn(work,conversation,new StudioTurnRequest("unclear","再改一下",1,1));
            assertEquals("CLARIFY_OUTLINE",result.stage());assertEquals(3,result.messages().size());
            assertEquals("你希望将结局调整成怎样的情绪？我们可以先讨论，稿件先保留。",result.messages().get(2).content());
        }
        mode="REVISE";
        try(var app=open()){
            var studio=app.getBean(StudioDialogueService.class);assertEquals("CLARIFY_OUTLINE",studio.read(work,conversation).stage());
            var result=studio.turn(work,conversation,new StudioTurnRequest("revision","改成悲剧",3,1));
            assertEquals("COMPLETED",result.outcome());assertEquals(2,result.outlines().size());
            assertEquals("完整的悲剧修订稿",result.outlines().get(1).content());
            String child="studio:"+java.util.UUID.nameUUIDFromBytes("revision".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertNotNull(app.getBean(com.shinianjava.application.outline.session.OutlineReviewSessionService.class).traceForOperation(work,conversation,child),"业务回执落库后仍应保留本进程的原始轨迹供手动导出");
        }
        try(var app=open()){
            var studio=app.getBean(StudioDialogueService.class);assertEquals("REVIEW_OUTLINE",studio.read(work,conversation).stage());
            assertEquals(2,studio.get(work,conversation,"revision").outlines().size());
        }
    }

    @Test void firstOutlineGenerationRejectsAuthorMessagesChangedDuringModelWait()throws Exception{
        var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
        try(var app=open()){
            String work=app.getBean(WorkService.class).create("不能保存过期生成").id();
            var chats=app.getBean(WorkConversationService.class);String conversation=chats.create(work).id();chats.addUserMessage(work,conversation,"生成首稿");
            var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
            var service=new FirstOutlineGenerationService(app.getBean(WorkService.class),chats,app.getBean(WorkRequirementService.class),app.getBean(OutlineVersionService.class),input->{
                entered.countDown();try{assertTrue(release.await(15,java.util.concurrent.TimeUnit.SECONDS));}catch(InterruptedException ex){throw new RuntimeException(ex);}return "过期结果";
            });
            service.useOperationJournal(app.getBean(com.shinianjava.application.persistence.MySqlOperationJournal.class));
            var future=pool.submit(()->service.generate(work,conversation,new GenerateFirstOutlineRequest("late",0)));
            assertTrue(entered.await(15,java.util.concurrent.TimeUnit.SECONDS));
            try{chats.addUserMessage(work,conversation,"我增加一个要求");}finally{release.countDown();}
            var error=assertThrows(java.util.concurrent.ExecutionException.class,()->future.get(15,java.util.concurrent.TimeUnit.SECONDS));
            assertInstanceOf(org.springframework.web.server.ResponseStatusException.class,error.getCause());
            assertEquals(409,((org.springframework.web.server.ResponseStatusException)error.getCause()).getStatusCode().value());
            assertTrue(app.getBean(OutlineVersionService.class).getHistory(work).isEmpty());
        }finally{pool.shutdownNow();}
    }

    @Test void platformSelectionReceiptReplaysAfterRestartEvenWhenOriginalBasisIsNoLongerCurrent(){
        String work,conversation;
        var input=new com.shinianjava.application.publication.PublicationRequest.Input("OPTION","zhihu_yanxuan_female",null);
        var request=new com.shinianjava.application.publication.PublicationRequest("choose",1,0L,0L,input);
        try(var app=open()){
            work=app.getBean(WorkService.class).create("平台回执").id();var chats=app.getBean(WorkConversationService.class);conversation=chats.create(work).id();
            chats.addUserMessage(work,conversation,"开始");var outlines=app.getBean(OutlineVersionService.class);
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,()->outlines.createPending(work,"完整大纲",0));outlines.accept(work,1);
            assertEquals("SELECTED",app.getBean(com.shinianjava.application.publication.PublicationService.class).select(work,conversation,request).outcome());
        }
        try(var app=open()){
            var service=app.getBean(com.shinianjava.application.publication.PublicationService.class);
            assertEquals(1,service.select(work,conversation,request).receipt().revision());
            assertEquals("SELECTED",service.get(work,conversation,"choose").outcome());
            assertEquals(1,service.history(work,conversation).size());
            var changed=new com.shinianjava.application.publication.PublicationRequest("choose",1,0L,0L,new com.shinianjava.application.publication.PublicationRequest.Input("OPTION","zhihu_yanxuan_male",null));
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.select(work,conversation,changed));
        }
    }

    @Test void discussionReplyAndToolTraceReplayAfterRestart() {
        mode = "CHAT";
        String work, conversation;
        var request = new StudioTurnRequest("research", "先聊聊", 1, 1);
        try (var app = open()) {
            work = app.getBean(WorkService.class).create("只读讨论回执").id();
            var chats = app.getBean(WorkConversationService.class);
            conversation = chats.create(work).id();
            chats.addUserMessage(work, conversation, "讨论粘合情节的线索");
            var outlines = app.getBean(OutlineVersionService.class);
            chats.commitIfMessagesUnchanged(work, conversation, chats.getMessages(work, conversation), 0,
                    () -> outlines.createPending(work, "完整大纲", 0));
            outlines.accept(work, 1);
            var result = app.getBean(StudioDialogueService.class).turn(work, conversation, request);
            assertEquals("COMPLETED", result.outcome());
            assertEquals("从主角的错误判断展开。", result.messages().get(2).content());
            assertEquals("FINAL_ANSWER", result.dialogueTrace().stopReason());
        }
        try (var app = open()) {
            var studio = app.getBean(StudioDialogueService.class);
            var result = studio.turn(work, conversation, request);
            assertEquals(3, result.messages().size());
            assertEquals(result.dialogueTrace(), studio.get(work, conversation, "research").dialogueTrace());
            assertEquals("database-test-model", result.dialogueTrace().modelName());
            assertEquals(1, discussionCalls.get());
        }
    }

    @Test void invalidDecisionNaturalReplyReplaysAfterRestartAndAllowsAnotherTurn() {
        mode = "INVALID_CREATIVE";
        String work, conversation;
        var request = new StudioTurnRequest("natural-fallback", "讨论人物", 0, null);
        try (var app = open()) {
            work = app.getBean(WorkService.class).create("灯塔来信").id();
            conversation = app.getBean(WorkConversationService.class).create(work).id();
            var studio = app.getBean(StudioDialogueService.class);
            var result = studio.turn(work, conversation, request);
            assertEquals("PARTIAL", result.outcome());
            assertEquals("INVALID_DECISION_JSON", result.error().code());
            assertEquals("从主角的错误判断展开。", result.messages().get(1).content());
            assertTrue(result.outlines().isEmpty());
        }
        try (var app = open()) {
            var studio = app.getBean(StudioDialogueService.class);
            var replay = studio.turn(work, conversation, request);
            assertEquals("PARTIAL", replay.outcome());
            assertEquals(2, replay.messages().size());
            assertEquals(replay, studio.get(work, conversation, "natural-fallback"));
            assertEquals(1, discussionCalls.get());
            var next = studio.turn(work, conversation, new StudioTurnRequest("next-discussion", "继续讨论", 2, null));
            assertEquals("PARTIAL", next.outcome());
            assertEquals(4, next.messages().size());
            assertEquals(2, discussionCalls.get());
            assertEquals(0, generations.get());
            assertEquals(0, app.getBean(WorkRequirementService.class).getSnapshot(work).version());
        }
    }

    @TestConfiguration(proxyBeanMethods=false)
    static class Fakes {
        @Bean @Primary com.shinianjava.application.discussion.OutlineDiscussionGenerator fakeDiscussion(){
            return (input,trace)->"你希望将结局调整成怎样的情绪？我们可以先讨论，稿件先保留。";
        }
        @Bean @Primary CreativeTurnInterpreter fakeCreative(){return input->{
            if ("INVALID_CREATIVE".equals(mode)) throw ModelCallException.diagnosed(
                    ModelCallException.FailureCode.INVALID_DECISION_JSON, "invalid")
                    .atStage(ModelCallException.Stage.CREATIVE_DECISION);
            if("PROPOSE".equals(mode))return new CreativeTurnDecision("creative-turn-v2",CreativeTurnDecision.Action.ASK_REQUIREMENT_CHANGE,"作者改变结局","确认改为悲剧吗？",List.of(),List.of(),List.of(new RequirementChange("ending","温暖","悲剧","改成悲剧")));
            return new CreativeTurnDecision("creative-turn-v2",CreativeTurnDecision.Action.GENERATE_OUTLINE,"已确认","",List.of(),List.of(),List.of());
        };}
        @Bean @Primary FirstOutlineGenerator fakeGenerator(){return input->{generations.incrementAndGet();if("FAIL_GENERATION".equals(mode))throw new ModelCallException("模拟生成失败");return "悲剧版待审完整大纲";};}
        @Bean @Primary RequirementAnswerInterpreter fakeAnswer(){
            var fake=mock(RequirementAnswerInterpreter.class);when(fake.interpret(any(),any())).thenAnswer(call->{confirmations.incrementAndGet();return new RequirementAnswerDecision(RequirementAnswerDecision.Action.CONFIRM,"明确确认",null,List.of());});return fake;
        }
        @Bean @Primary StudioIntentInterpreter fakeDomain(){return input->new StudioIntentInterpreter.Decision(
                "CHAT".equals(mode) ? StudioIntentInterpreter.Route.CHAT : StudioIntentInterpreter.Route.OUTLINE_REVIEW,
                input.messages().get(input.messages().size()-1).content(), "CHAT".equals(mode) ? "讨论" : null);}
        @Bean @Primary com.shinianjava.llm.ModelClient fakeDialogueModel() throws Exception {
            var model = mock(com.shinianjava.llm.ModelClient.class);
            when(model.supportsToolCalling()).thenReturn(true);
            when(model.modelName()).thenReturn("database-test-model");
            when(model.completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
                assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                discussionCalls.incrementAndGet();
                return new com.shinianjava.llm.toolcalling.ToolModelCompletion(
                        com.shinianjava.llm.toolcalling.ToolMessage.assistant("从主角的错误判断展开。"), "stop");
            });
            when(model.complete(anyString(),anyList(),anyInt())).thenAnswer(call -> {
                assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                discussionCalls.incrementAndGet();
                return new com.shinianjava.llm.ModelCompletion("从主角的错误判断展开。", "stop", false);
            });
            return model;
        }
        @Bean @Primary OutlineRevisionGenerator fakeRevision(){return (input,trace)->"完整的悲剧修订稿";}
        @Bean @Primary OutlineIntentInterpreter fakeOutline(){return input->{
            if("UNCLEAR".equals(mode))return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.AMBIGUOUS,
                    List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.UNKNOWN,null,List.of(new OutlineUnderstanding.Evidence(input.messageRef(),input.userMessage())))),OutlineUnderstanding.Relation.SINGLE,null,OutlineUnderstanding.Ambiguity.UNSPECIFIED,.5);
            if(input.clarification()!=null)assertEquals("你希望将结局调整成怎样的情绪？我们可以先讨论，稿件先保留。",input.clarification().question());
            return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.UNDERSTOOD,
                    List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,input.targetRef(),List.of(new OutlineUnderstanding.Evidence(input.messageRef(),input.userMessage())))),OutlineUnderstanding.Relation.SINGLE,"改成悲剧",null,.99);
        };}
    }
}
