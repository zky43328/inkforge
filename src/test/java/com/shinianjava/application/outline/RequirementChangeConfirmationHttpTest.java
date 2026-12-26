package com.shinianjava.application.outline;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real MVC/decoders/services; replace only external transport and disk. No semantic quality claim. */
class RequirementChangeConfirmationHttpTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private final WorkService works=new WorkService();
    private final WorkConversationService conversations=new WorkConversationService(works);
    private final WorkRequirementService requirements=new WorkRequirementService(conversations,works);
    private final MemoryStore store=new MemoryStore();
    private final Transport model=new Transport();
    private OutlineVersionService versions;
    private String work,conversation;
    private static final String CHANGE="我想把温暖团圆改成悲剧，改成冷峻风格。";
    private static final String YES="是，就改成悲剧和冷峻风格，其他细节你来定。";

    @BeforeEach void setup() throws IOException{
        work=works.create("未来来信").id();
        conversation=conversations.create(work).id();
        conversations.addUserMessage(work,conversation,"温暖团圆，轻松风格。");
        requirements.confirm(work,"ending","温暖团圆",conversation,0);
        requirements.confirm(work,"tone","轻松",conversation,0);
        conversations.addUserMessage(work,conversation,CHANGE);
        versions=new OutlineVersionService(works,new WritingSnapshotService(store));
    }
    @Test void confirmationAtomicallyUpdatesBothRequirementsThenGeneratesPendingAndReplays() {
        runner().run(ctx -> {
            var mvc=mvc(ctx);
            String question=propose(mvc,proposal());
            var before=requirements.getSnapshot(work);
            assertEquals(2,before.version());
            assertEquals("温暖团圆",before.requirements().get(0).value());
            conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));
            enqueue(turn("GENERATE_OUTLINE",3,YES));
            enqueue("悲剧大纲待审稿");
            String first=send(mvc,question,"confirm",3,200);
            var result=mapper.readTree(first);
            assertEquals("CONFIRMED",result.path("outcome").asString());
            assertEquals("PENDING_REVIEW",result.path("nextTurn").path("outline").path("status").asString());
            assertEquals(3,requirements.getSnapshot(work).version(),"one atomic batch, not two confirms");
            assertEquals(List.of("悲剧","冷峻"),requirements.getRequirements(work).stream().map(r->r.value()).toList());
            assertTrue(requirements.getRequirements(work).stream().allMatch(r->r.sourceMessageIndex()==3));
            assertEquals(4,conversations.getMessages(work,conversation).size());
            assertNull(versions.getCurrentAccepted(work));
            var confirmationInput=mapper.readTree(model.inputs.get(1).get(0).content());
            assertEquals(question,confirmationInput.path("question").path("id").asString());
            assertEquals("悲剧",confirmationInput.path("question").path("changes").get(0).path("newValue").asString());
            var nextInput=mapper.readTree(model.inputs.get(2).get(0).content());
            assertEquals(3,nextInput.path("requirements").path("version").asInt());
            assertEquals("悲剧",nextInput.path("requirements").path("requirements").get(0).path("value").asString());
            assertEquals(nextInput,mapper.readTree(model.inputs.get(3).get(0).content()));
            conversations.addUserMessage(work,conversation,"稍后看");
            for(String id:List.of("confirm","alias"))
                assertEquals(mapper.readTree(first),mapper.readTree(send(mvc,question,id,3,200)));
            assertEquals(4,model.calls);
            assertEquals(1,store.saves);
        });
    }
    @Test void confirmedRequirementsCanContinueAsQuestionInsteadOfGenerating() {
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());
            conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));enqueue(turn("ASK_DETAILS",3,YES));
            var result=mapper.readTree(send(mvc,q,"ask-next",3,200));
            assertEquals("CONFIRMED",result.path("outcome").asString());
            assertEquals("ASK_DETAILS",result.path("nextTurn").path("decision").path("action").asString());
            assertEquals(5,conversations.getMessages(work,conversation).size());
            assertEquals(3,requirements.getSnapshot(work).version());assertEquals(0,store.saves);
        });
    }
    @ParameterizedTest @ValueSource(strings={"DECLINE","CLARIFY"})
    void refusalOrAmbiguousAnswerDoesNotUpdateOrGenerate(String action){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());var before=requirements.getSnapshot(work);
            String text="我还没决定，先说说理由。";conversations.addUserMessage(work,conversation,text);
            enqueue(answer(action,3,text));
            var result=mapper.readTree(send(mvc,q,"answer",3,200));
            assertEquals(action.equals("DECLINE")?"DECLINED":"CLARIFY",result.path("outcome").asString());
            assertEquals(before,requirements.getSnapshot(work));assertEquals(2,model.calls);assertEquals(0,store.saves);
            if(action.equals("CLARIFY")){
                conversations.addUserMessage(work,conversation,YES);
                enqueue(answer("CONFIRM",5,YES));enqueue(turn("GENERATE_OUTLINE",5,YES));enqueue("悲剧大纲");
                send(mvc,q,"clearer",5,200);
                assertEquals(3,requirements.getSnapshot(work).version());
            }else{
                conversations.addUserMessage(work,conversation,YES);
                send(mvc,q,"too-late",5,409);assertEquals(2,model.calls);
            }
        });
    }
    @ParameterizedTest @ValueSource(strings={"key","old-value","duplicate","no-op","new-blank","foreign-source","missing-changes"})
    void invalidProposalCannotPublishQuestionOrModifyRequirements(String scenario){
        runner().run(ctx -> {
            String raw=proposal();
            raw=switch(scenario){
                case "key" -> raw.replace("\"key\":\"ending\"","\"key\":\"unknown\"");
                case "old-value" -> raw.replace("\"oldValue\":\"温暖团圆\"","\"oldValue\":\"编造\"");
                case "duplicate" -> raw.replace("\"key\":\"tone\"","\"key\":\"ending\"");
                case "no-op" -> raw.replace("\"newValue\":\"悲剧\"","\"newValue\":\"温暖团圆\"");
                case "new-blank" -> raw.replace("\"newValue\":\"悲剧\"","\"newValue\":\" \"");
                case "foreign-source" -> raw.replace("\"sourceQuote\":\"改成冷峻风格\"","\"sourceQuote\":\"不存在的原话\"");
                default -> raw.replace("\"requirementChanges\":[","\"unexpected\":[");
            };
            enqueue(raw);
            mvc(ctx).perform(post(turnUrl()).contentType(MediaType.APPLICATION_JSON).content(turnRequest("bad",1)))
                    .andExpect(status().isBadGateway());
            assertEquals(2,conversations.getMessages(work,conversation).size());
            assertEquals(2,requirements.getSnapshot(work).version());assertEquals(0,store.saves);
        });
    }
    @ParameterizedTest @ValueSource(strings={"requirements","message","outline","wrong-question","wrong-conversation","wrong-work"})
    void staleOrUnboundQuestionCannotInterpretConfirmation(String scenario){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());
            if(scenario.equals("message"))conversations.addUserMessage(work,conversation,"插入的另一条消息");
            conversations.addUserMessage(work,conversation,YES);
            if(scenario.equals("requirements"))requirements.confirm(work,"tone","写实",conversation,0);
            if(scenario.equals("outline"))versions.createPending(work,"独立大纲",0);
            if(scenario.equals("wrong-question"))q="missing";
            if(scenario.equals("wrong-conversation"))conversation=conversations.create(work).id();
            if(scenario.equals("wrong-work"))work=works.create("other").id();
            send(mvc,q,"stale",scenario.equals("message")?4:3,scenario.equals("wrong-work")?403:409);
            assertEquals(1,model.calls);
        });
    }
    @ParameterizedTest @ValueSource(strings={"requirements","message","outline"})
    void changesDuringConfirmationCannotCommitModelDecision(String scenario){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());
            conversations.addUserMessage(work,conversation,YES);enqueue(answer("CONFIRM",3,YES));
            model.during=call->{if(call==2)change(scenario);};
            send(mvc,q,"race",3,409);
            assertEquals("温暖团圆",requirements.getRequirements(work).get(0).value());
            assertEquals(2,model.calls);
        });
    }
    @ParameterizedTest @ValueSource(strings={"bad-evidence","unknown-field","duplicate","trailing","length","tool_calls","invalid-action","reply-on-confirm"})
    void invalidConfirmationNeverMutates(String scenario){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            String raw=answer("CONFIRM",3,YES);
            raw=switch(scenario){
                case "bad-evidence" -> raw.replace(YES,"虚构原话");
                case "unknown-field" -> raw.replace("\"reason\":","\"extra\":1,\"reason\":");
                case "duplicate" -> raw.replace("\"action\":\"CONFIRM\"","\"action\":\"DECLINE\",\"action\":\"CONFIRM\"");
                case "trailing" -> raw+" {}";
                case "invalid-action" -> raw.replace("CONFIRM","UPDATE_ANYTHING");
                case "reply-on-confirm" -> raw.replace("\"reply\":null","\"reply\":\"我已经保存\"");
                default -> raw;
            };
            model.outputs.add(provider(raw,scenario.equals("length")||scenario.equals("tool_calls")?scenario:"stop"));
            send(mvc,q,"bad",3,502);send(mvc,q,"bad",3,502);
            assertEquals(2,model.calls);assertEquals(2,requirements.getSnapshot(work).version());
            assertEquals(4,conversations.getMessages(work,conversation).size());assertEquals(0,store.saves);
        });
    }
    @ParameterizedTest @ValueSource(strings={"judgment","generation","disk"})
    void continuationFailureKeepsConfirmationAndNewOperationRetriesOnlyContinuation(String failure){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));
            if(failure.equals("judgment"))enqueue("{");
            else {enqueue(turn("GENERATE_OUTLINE",3,YES));enqueue("悲剧大纲");}
            store.fail=failure.equals("disk");
            if(failure.equals("generation"))model.during=call->{if(call==4)throw new com.shinianjava.llm.ModelCallException("offline");};
            String result=send(mvc,q,"partial",3,200);
            assertEquals("CONFIRMED_CONTINUATION_FAILED",mapper.readTree(result).path("outcome").asString());
            assertEquals(3,requirements.getSnapshot(work).version());assertTrue(versions.getHistory(work).isEmpty());
            int calls=model.calls;
            assertEquals(mapper.readTree(result),mapper.readTree(send(mvc,q,"partial",3,200)));
            assertEquals(calls,model.calls);
            store.fail=false;model.during=call->{};enqueue(turn("GENERATE_OUTLINE",3,YES));enqueue("重试的悲剧大纲");
            var retried=mapper.readTree(send(mvc,q,"resume",3,200));
            assertEquals("CONFIRMED",retried.path("outcome").asString());
            assertEquals(calls+2,model.calls);assertEquals(3,requirements.getSnapshot(work).version());
            assertEquals("重试的悲剧大纲",versions.getHistory(work).get(0).content());
        });
    }
    @Test void partialConfirmationCannotResumeOnNewerRequirements(){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));enqueue("{");send(mvc,q,"partial",3,200);
            requirements.confirm(work,"tone","写实",conversation,0);
            send(mvc,q,"resume",3,409);assertEquals(3,model.calls);
        });
    }
    @ParameterizedTest @ValueSource(strings={"judgment-message","judgment-requirements","judgment-outline",
            "generation-message","generation-requirements","generation-outline"})
    void continuationNeverReplacesItsConfirmedBasisWithNewerContext(String scenario){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));enqueue(turn("GENERATE_OUTLINE",3,YES));enqueue("不能保存的旧依据大纲");
            int changedAt=scenario.startsWith("judgment")?3:4;
            model.during=call->{if(call==changedAt)change(scenario.substring(scenario.indexOf('-')+1));};
            var result=mapper.readTree(send(mvc,q,"changed",3,200));
            assertEquals("CONFIRMED_CONTINUATION_FAILED",result.path("outcome").asString());
            assertEquals("BASIS_CHANGED",result.path("continuationError").path("code").asString());
            assertEquals(3,result.path("confirmedRequirements").path("version").asInt());
            assertEquals("悲剧",requirements.getRequirements(work).get(0).value());
            assertTrue(versions.getHistory(work).stream().noneMatch(v->v.content().equals("不能保存的旧依据大纲")));
            assertEquals(changedAt,model.calls);
            send(mvc,q,"stale-resume",3,409);assertEquals(changedAt,model.calls);
        });
    }
    @Test void operationIdentityCannotBeReboundAndBoundedAliasesKeepHistoricalReplay(){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));enqueue(turn("GENERATE_OUTLINE",3,YES));enqueue("待审大纲");
            var service=ctx.getBean(com.shinianjava.application.requirement.change.RequirementChangeAnswerService.class);
            var request=new com.shinianjava.application.requirement.change.RequirementChangeAnswerRequest("original",q,3);
            var result=service.answer(work,conversation,request);
            send(mvc,"different-question","original",3,409);send(mvc,q,"original",1,409);
            for(int i=1;i<1024;i++)assertEquals(result,service.answer(work,conversation,
                    new com.shinianjava.application.requirement.change.RequirementChangeAnswerRequest("alias-"+i,q,3)));
            send(mvc,q,"overflow",3,409);
            assertEquals(result,service.answer(work,conversation,request));
            assertEquals(4,model.calls);assertEquals(3,requirements.getSnapshot(work).version());
        });
    }
    @Test void invalidSecondReplacementDoesNotPartiallyCommitFirst(){
        var before=requirements.getSnapshot(work);
        var invalid=List.of(
            new com.shinianjava.application.requirement.change.RequirementChange("ending","温暖团圆","悲剧","改成悲剧"),
            new com.shinianjava.application.requirement.change.RequirementChange("tone","错误的旧值","冷峻","改成冷峻"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->requirements.confirmReplacements(work,2,invalid,conversation,1));
        assertEquals(before,requirements.getSnapshot(work));
    }
    @Test void questionIdIsMandatoryAndUserCannotSkipToUnrelatedAnswer(){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            for(String body:List.of("{}","{\"operationId\":\"x\",\"sourceMessageIndex\":3}",
                    "{\"operationId\":\"x\",\"questionId\":\" \",\"sourceMessageIndex\":3}",
                    "{\"operationId\":\"x\",\"questionId\":\"q\",\"sourceMessageIndex\":-1}")){
                mvc.perform(post("/works/"+work+"/conversations/"+conversation+"/requirement-change-answers")
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
            }
            send(mvc,q,"assistant-source",2,400);assertEquals(1,model.calls);
        });
    }
    @Test void confirmationWaitAllowsAuthorChangesAndRejectsConcurrentDuplicate(){
        runner().run(ctx -> {
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
            var pool=Executors.newFixedThreadPool(2);
            model.during=call->{if(call==2){entered.countDown();try{assertTrue(release.await(5,TimeUnit.SECONDS));}
                catch(InterruptedException ex){throw new AssertionError(ex);}}};
            try{
                var pending=pool.submit(()->send(mvc,q,"waiting",3,409));
                assertTrue(entered.await(5,TimeUnit.SECONDS));
                send(mvc,q,"waiting",3,409);send(mvc,q,"alias",3,409);
                pool.submit(()->requirements.confirm(work,"tone","写实",conversation,0)).get(2,TimeUnit.SECONDS);
                release.countDown();pending.get(5,TimeUnit.SECONDS);assertEquals(2,model.calls);
            }finally{release.countDown();pool.shutdownNow();}
        });
    }
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "decision-json,CREATIVE_DECISION,INVALID_DECISION_JSON",
        "decision-fields,CREATIVE_DECISION,INVALID_DECISION_FIELDS",
        "decision-evidence,CREATIVE_DECISION,INVALID_DECISION_EVIDENCE",
        "decision-reply,CREATIVE_DECISION,INVALID_DECISION_REPLY",
        "decision-length,CREATIVE_DECISION,OUTPUT_TRUNCATED",
        "generation-length,OUTLINE_GENERATION,OUTPUT_TRUNCATED",
        "generation-empty,OUTLINE_GENERATION,EMPTY_MODEL_OUTPUT",
        "generation-tools,OUTLINE_GENERATION,TOOL_CALLS_NOT_SUPPORTED",
        "generation-io,OUTLINE_GENERATION,MODEL_TRANSPORT_FAILED",
        "generation-unknown,OUTLINE_GENERATION,MODEL_CALL_FAILED"
    })
    void continuationFailureReportsSafeStageAndTypedCauseWithoutLosingConfirmation(
            String scenario,String stage,String causeCode){
        runner().run(ctx->{
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));
            String decision=turn("GENERATE_OUTLINE",3,YES);
            if(scenario.equals("decision-json"))decision="{PRIVATE_MODEL_OUTPUT";
            if(scenario.equals("decision-fields"))decision=decision.replace("\"reason\":","\"secret\":\"PRIVATE_MODEL_OUTPUT\",\"reason\":");
            if(scenario.equals("decision-evidence"))decision=decision.replace(YES,"PRIVATE_MODEL_OUTPUT");
            if(scenario.equals("decision-reply"))decision=decision.replace("\"reply\":null","\"reply\":\"PRIVATE_MODEL_OUTPUT\"");
            model.outputs.add(provider(decision,scenario.equals("decision-length")?"length":"stop"));
            if(scenario.startsWith("generation")){
                String text=scenario.equals("generation-empty")?" ":"PRIVATE_MODEL_OUTPUT";
                String finish=scenario.equals("generation-length")?"length":scenario.equals("generation-tools")?"tool_calls":"stop";
                model.outputs.add(provider(text,finish));
                if(scenario.equals("generation-io"))model.ioAt=4;
                if(scenario.equals("generation-unknown"))model.during=call->{if(call==4)
                    throw new com.shinianjava.llm.ModelCallException("PRIVATE_MODEL_OUTPUT Bearer PRIVATE_API_KEY");};
            }
            String first=send(mvc,q,"diagnose",3,200);
            var result=mapper.readTree(first);
            assertEquals("CONFIRMED_CONTINUATION_FAILED",result.path("outcome").asString());
            assertEquals("MODEL_CALL_FAILED",result.path("continuationError").path("code").asString());
            assertEquals(stage,result.path("continuationError").path("stage").asString());
            assertEquals(causeCode,result.path("continuationError").path("causeCode").asString());
            assertFalse(result.path("continuationError").path("detail").asString().isBlank());
            assertFalse(first.contains("PRIVATE_MODEL_OUTPUT"));
            assertFalse(first.contains("PRIVATE_API_KEY"));
            assertEquals(3,requirements.getSnapshot(work).version());assertTrue(versions.getHistory(work).isEmpty());
            int calls=model.calls;
            assertEquals(mapper.readTree(first),mapper.readTree(send(mvc,q,"diagnose",3,200)));
            assertEquals(calls,model.calls);
        });
    }
    @Test void committedProposalAndAuthorAnswerAreExplicitlyHandedToBothFollowingModelSteps(){
        runner().run(ctx->{
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));enqueue(turn("GENERATE_OUTLINE",3,YES));enqueue("悲剧待审大纲");
            send(mvc,q,"commit-context",3,200);
            var decisionInput=mapper.readTree(model.inputs.get(2).get(0).content());
            var committed=decisionInput.path("confirmedRequirementChange");
            assertEquals(q,committed.path("questionId").asString());
            assertEquals(conversation,committed.path("conversationId").asString());
            assertEquals(3,committed.path("sourceMessageIndex").asInt());
            assertEquals(2,committed.path("previousRequirementVersion").asInt());
            assertEquals(3,committed.path("confirmedRequirementVersion").asInt());
            assertEquals("温暖团圆",committed.path("changes").get(0).path("oldValue").asString());
            assertEquals("悲剧",committed.path("changes").get(0).path("newValue").asString());
            assertEquals("悲剧",decisionInput.path("requirements").path("requirements").get(0).path("value").asString());
            assertEquals(YES,decisionInput.path("currentAuthorMessage").path("content").asString());
            assertEquals(decisionInput,mapper.readTree(model.inputs.get(3).get(0).content()));
            assertEquals(List.of(1024,1024,1024,8192),model.budgets);
            assertEquals(3,requirements.getSnapshot(work).version());
            assertEquals("PENDING_REVIEW",versions.getHistory(work).get(0).status().name());
        });
    }
    @Test void explicitRetryPreservesCommittedContextWithoutReconfirmingRequirements(){
        runner().run(ctx->{
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));enqueue("{");
            send(mvc,q,"first-context-failure",3,200);
            var before=mapper.readTree(model.inputs.get(2).get(0).content());
            assertEquals(q,before.path("confirmedRequirementChange").path("questionId").asString());
            enqueue(turn("GENERATE_OUTLINE",3,YES));enqueue("重试待审大纲");
            var result=mapper.readTree(send(mvc,q,"context-resume",3,200));
            assertEquals("CONFIRMED",result.path("outcome").asString());
            assertEquals(before,mapper.readTree(model.inputs.get(3).get(0).content()));
            assertEquals(before,mapper.readTree(model.inputs.get(4).get(0).content()));
            assertEquals(3,requirements.getSnapshot(work).version());assertEquals(5,model.calls);
        });
    }
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "unknown-key,REQUIREMENT_KEY_UNKNOWN",
        "duplicate-key,REQUIREMENT_KEY_DUPLICATE",
        "action-mismatch,REQUIREMENT_KEYS_ACTION_MISMATCH",
        "keys-null,REQUIREMENT_KEYS_NOT_ARRAY",
        "changes-null,REQUIREMENT_CHANGES_NOT_ARRAY",
        "old-value,REQUIREMENT_OLD_VALUE_MISMATCH",
        "unchanged-value,REQUIREMENT_VALUE_UNCHANGED",
        "quote,REQUIREMENT_CHANGE_QUOTE_MISMATCH",
        "changed-key-duplicate,REQUIREMENT_CHANGE_KEY_DUPLICATE",
        "key-sets,REQUIREMENT_CHANGE_KEYS_MISMATCH"
    })
    void invalidRequirementDecisionIdentifiesTheExactFieldRuleAndKeepsSavedRequirements(
            String scenario,String causeCode){
        runner().run(ctx->{
            var mvc=mvc(ctx);String q=propose(mvc,proposal());conversations.addUserMessage(work,conversation,YES);
            enqueue(answer("CONFIRM",3,YES));
            var node=(tools.jackson.databind.node.ObjectNode)mapper.readTree(turn("ASK_REQUIREMENT_CHANGE",3,YES));
            var keys=node.putArray("requirementKeys");keys.add("ending");
            var changes=node.putArray("requirementChanges");
            var change=changes.addObject().put("key","ending").put("oldValue","悲剧")
                    .put("newValue","圆满").put("sourceQuote",YES);
            switch(scenario){
                case "unknown-key" -> keys.add("PRIVATE_UNKNOWN_KEY");
                case "duplicate-key" -> keys.add("ending");
                case "action-mismatch" -> {node.put("action","GENERATE_OUTLINE");node.putNull("reply");}
                case "keys-null" -> node.putNull("requirementKeys");
                case "changes-null" -> node.putNull("requirementChanges");
                case "old-value" -> change.put("oldValue","温暖团圆");
                case "unchanged-value" -> change.put("newValue","悲剧");
                case "quote" -> change.put("sourceQuote","PRIVATE_MISSING_QUOTE");
                case "changed-key-duplicate" -> changes.addObject().put("key","ending").put("oldValue","悲剧")
                        .put("newValue","圆满").put("sourceQuote",YES);
                case "key-sets" -> {change.put("key","tone");change.put("oldValue","冷峻");change.put("newValue","柔和");}
            }
            enqueue(mapper.writeValueAsString(node));
            String raw=send(mvc,q,"field-rule",3,200);
            var result=mapper.readTree(raw);
            assertEquals("CREATIVE_DECISION",result.path("continuationError").path("stage").asString());
            assertEquals(causeCode,result.path("continuationError").path("causeCode").asString());
            assertFalse(raw.contains("PRIVATE_UNKNOWN_KEY"));assertFalse(raw.contains("PRIVATE_MISSING_QUOTE"));
            assertEquals(3,requirements.getSnapshot(work).version());assertTrue(versions.getHistory(work).isEmpty());
            assertEquals(3,model.calls,"invalid decision cannot silently start generation");
        });
    }
    private void change(String kind){
        switch(kind){
            case "requirements" -> requirements.confirm(work,"tone","写实",conversation,0);
            case "message" -> conversations.addUserMessage(work,conversation,"又有想法");
            case "outline" -> versions.createPending(work,"并行大纲",0);
        }
    }
    private String propose(MockMvc mvc,String raw)throws Exception{
        enqueue(raw);
        String response=mvc.perform(post(turnUrl()).contentType(MediaType.APPLICATION_JSON).content(turnRequest("propose",1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requirementQuestion.id").isNotEmpty())
                .andExpect(jsonPath("$.assistantMessage.content").value(org.hamcrest.Matchers.containsString("温暖团圆 → 悲剧")))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response).path("requirementQuestion").path("id").asString();
    }
    private String proposal(){
        return """
            {"schemaVersion":"creative-turn-v2","action":"ASK_REQUIREMENT_CHANGE","reason":"作者提出新结局及风格",
            "reply":"是否更新以下要求？","evidence":[{"messageIndex":1,"quote":"我想把温暖团圆改成悲剧"}],
            "requirementKeys":["ending","tone"],"requirementChanges":[
            {"key":"ending","oldValue":"温暖团圆","newValue":"悲剧","sourceQuote":"温暖团圆改成悲剧"},
            {"key":"tone","oldValue":"轻松","newValue":"冷峻","sourceQuote":"改成冷峻风格"}]}
            """;
    }
    private String turn(String action,int index,String quote){
        return mapper.writeValueAsString(Map.of("schemaVersion","creative-turn-v2","action",action,
                "reason","根据当前作者意图","reply",action.equals("GENERATE_OUTLINE")?"PLACEHOLDER":"还希望哪种叙事视角？",
                "evidence",List.of(Map.of("messageIndex",index,"quote",quote)),"requirementKeys",List.of(),
                "requirementChanges",List.of())).replace("\"PLACEHOLDER\"","null");
    }
    private String answer(String action,int index,String quote){
        return mapper.writeValueAsString(Map.of("schemaVersion","requirement-answer-v1","action",action,"reason","理解本次回答",
                "reply",action.equals("CONFIRM")?"PLACEHOLDER":"先保留旧要求，请明确是否更新整组要求。",
                "evidence",List.of(Map.of("messageIndex",index,"quote",quote)))).replace("\"PLACEHOLDER\"","null");
    }
    private String send(MockMvc mvc,String q,String id,int source,int status)throws Exception{
        return mvc.perform(post("/works/"+work+"/conversations/"+conversation+"/requirement-change-answers")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                        Map.of("questionId",q,"operationId",id,"sourceMessageIndex",source))))
                .andExpect(status().is(status)).andReturn().getResponse().getContentAsString();
    }
    private String turnUrl(){return "/works/"+work+"/conversations/"+conversation+"/creative-turns";}
    private String turnRequest(String id,int source){return mapper.writeValueAsString(Map.of("operationId",id,"sourceMessageIndex",source));}
    private void enqueue(String raw){model.outputs.add(provider(raw,"stop"));}
    private String provider(String content,String finish){
        var root=mapper.createObjectNode();
        root.putArray("choices").addObject().put("finish_reason",finish).putObject("message")
                .put("role","assistant").put("content",content);
        return mapper.writeValueAsString(root);
    }
    @TestConfiguration @ComponentScan(basePackages={"com.shinianjava.application.discussion.creation",
        "com.shinianjava.application.outline.generation","com.shinianjava.application.requirement.change"})
    static class Wiring{}
    private ApplicationContextRunner runner(){
        return new ApplicationContextRunner().withUserConfiguration(Wiring.class).withBean(DeepSeekClient.class,()->model)
                .withBean(WorkService.class,()->works).withBean(WorkConversationService.class,()->conversations)
                .withBean(WorkRequirementService.class,()->requirements).withBean(OutlineVersionService.class,()->versions);
    }
    private MockMvc mvc(ApplicationContext ctx){
        return MockMvcBuilders.standaloneSetup(ctx.getBeansWithAnnotation(RestController.class).values().toArray())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    private static class Transport extends DeepSeekClient{
        List<Integer> budgets=new ArrayList<>();
        int calls,ioAt=-1;Deque<String> outputs=new ArrayDeque<>();List<List<ChatMessage>> inputs=new ArrayList<>();
        IntConsumer during=call->{};
        Transport(){super("offline",1000);}
        @Override protected String sendCompletionPayload(String body,long timeoutMillis)throws IOException{
            var wire=new tools.jackson.databind.ObjectMapper().readTree(body);
            budgets.add(wire.path("max_tokens").asInt());
            var messages=new ArrayList<ChatMessage>();
            for(var message:wire.path("messages")) {
                if(!"system".equals(message.path("role").asString()))
                    messages.add(new ChatMessage(message.path("role").asString(),message.path("content").asString()));
            }
            calls++;inputs.add(List.copyOf(messages));
            if(calls==ioAt)throw new IOException("PRIVATE_MODEL_OUTPUT Bearer PRIVATE_API_KEY");
            assertFalse(outputs.isEmpty(),"unexpected model call");
            String response=outputs.removeFirst();during.accept(calls);return response;
        }
    }
    private static class MemoryStore implements WritingSnapshotStore{
        int saves;boolean fail;WritingSnapshot saved=new WritingSnapshot(new StoryDate(Map.of(),Map.of()),Map.of());
        public WritingSnapshot load(){return saved;}
        public void save(WritingSnapshot next)throws IOException{saves++;if(fail)throw new IOException("offline disk");saved=next;}
    }
}
