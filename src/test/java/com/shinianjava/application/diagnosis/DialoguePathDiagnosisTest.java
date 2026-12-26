package com.shinianjava.application.diagnosis;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.*;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.application.studio.StudioTurnRequest;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.*;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Mechanism characterization with scripted model outputs, not a quality or semantic-routing benchmark. */
@SpringBootTest
class DialoguePathDiagnosisTest {
    static final JsonMapper JSON=new JsonMapper();
    static final Path STORAGE;
    static final List<Object> RECORDS=new ArrayList<>();
    static {try{STORAGE=Files.createTempDirectory("shinian-dialogue-diagnosis-");Files.createDirectories(STORAGE.resolve("empty-cases"));}catch(Exception e){throw new ExceptionInInitializerError(e);}}
    @DynamicPropertySource static void storage(DynamicPropertyRegistry p){
        p.add("storage.snapshot-file",()->STORAGE.resolve("snapshot.json").toString());
        p.add("storage.stories-file",()->STORAGE.resolve("stories.json").toString());
        p.add("storage.candidates-file",()->STORAGE.resolve("candidates.json").toString());
        p.add("agent.cases.root",()->STORAGE.resolve("empty-cases").toString());
    }
    @Autowired WebApplicationContext context;
    @Autowired WorkService works;
    @Autowired WorkConversationService conversations;
    @Autowired WorkRequirementService requirements;
    @Autowired OutlineVersionService outlines;
    @Autowired DialogueAgent dialogue;
    @MockitoBean ModelClient model;
    MockMvc mvc;
    List<Object> calls;
    String work,conversation,action,decisionReply;
    boolean invalid,transport;
    JsonNode response;
    List<ChatMessage> prior;
    String testName;
    static final String TOOL_REPLY="FIXED_DISCUSSION_OUTPUT：我们可以比较来信动机。";
    static final String PLAIN_REPLY="FIXED_PLAIN_OUTPUT：先讨论，不执行写入。";
    static final String OUTLINE="FIXED_OUTLINE_OUTPUT：钟表匠查信，发现救援线索，结尾留下悬念。";

    @BeforeEach void setup(TestInfo info)throws Exception{
        reset(model);calls=new ArrayList<>();testName=info.getDisplayName();invalid=false;transport=false;
        action="DISCUSS";decisionReply="FIXED_DECISION_REPLY：我们先比较朋友来信的动机。";
        mvc=MockMvcBuilders.webAppContextSetup(context).build();
        when(model.modelName()).thenReturn("fixed-offline-diagnosis");
        when(model.toolProtocol()).thenReturn("fixed-tools-v1");
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.completeJson(anyString(),anyList())).thenAnswer(c->{
            String prompt=c.getArgument(0);List<ChatMessage> messages=c.getArgument(1);
            calls.add(Map.of("kind","JSON_DECISION","prompt",prompt,"messages",messages));
            if(transport)throw new java.io.IOException("fixed offline transport failure");
            if(invalid)return completion("{} {}");
            var input=JSON.readTree(messages.get(0).content());
            var source=input.path("currentAuthorMessage");
            var d=new LinkedHashMap<String,Object>();d.put("schemaVersion","creative-turn-v2");d.put("action",action);
            d.put("reason","固定替身指定分支，不代表模型判断正确");d.put("reply",action.equals("GENERATE_OUTLINE")?null:decisionReply);
            d.put("evidence",List.of(Map.of("messageIndex",source.path("messageIndex").asInt(),"quote",source.path("content").asString())));
            d.put("requirementKeys",action.equals("ASK_REQUIREMENT_CHANGE")?List.of("ending"):List.of());
            d.put("requirementChanges",action.equals("ASK_REQUIREMENT_CHANGE")?List.of(Map.of("key","ending","oldValue","团圆","newValue","悬念","sourceQuote",source.path("content").asString())):List.of());
            return completion(JSON.writeValueAsString(d));
        });
        when(model.completeWithTools(anyString(),anyList(),anyList(),anyInt(),anyLong())).thenAnswer(c->{
            calls.add(Map.of("kind","TOOL_DISCUSSION","prompt",c.<Object>getArgument(0),"messages",c.<Object>getArgument(1),"tools",c.<Object>getArgument(2),"maxOutputTokens",c.<Object>getArgument(3)));
            return new ToolModelCompletion(ToolMessage.assistant(TOOL_REPLY),"stop");
        });
        when(model.complete(anyString(),anyList(),anyInt())).thenAnswer(c->{
            String p=c.getArgument(0);boolean outline=p.equals(BuiltinPrompt.OUTLINE_FIRST.text());
            calls.add(Map.of("kind",outline?"OUTLINE_GENERATION":"PLAIN_DISCUSSION","prompt",p,"messages",c.<Object>getArgument(1),"maxOutputTokens",c.<Object>getArgument(2)));
            return completion(outline?OUTLINE:PLAIN_REPLY);
        });
    }
    static ModelCompletion completion(String s){return new ModelCompletion(s,"stop",false);}
    JsonNode scenario(String id)throws Exception{
        try(var in=getClass().getResourceAsStream("/diagnosis/dialogue-scenarios.json")){
            for(var n:JSON.readTree(in))if(n.path("id").asString().equals(id))return n;
        }throw new IllegalArgumentException(id);
    }
    void fixture(String id)throws Exception{
        var s=scenario(id);work=works.create(s.path("idea").asString()).id();conversation=conversations.create(work).id();
        for(var m:s.path("history")){
            if(m.path("role").asString().equals("user"))conversations.addUserMessage(work,conversation,m.path("content").asString());
            else conversations.addAssistantMessage(work,conversation,conversations.getMessages(work,conversation).size(),m.path("content").asString());
        }
        prior=conversations.getMessages(work,conversation);
    }
    JsonNode send(String text,String id)throws Exception{
        String body=JSON.writeValueAsString(new StudioTurnRequest(id,text,conversations.getMessages(work,conversation).size(),null));
        response=JSON.readTree(mvc.perform(post("/works/"+work+"/conversations/"+conversation+"/turns").contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return response;
    }
    String last(){var m=conversations.getMessages(work,conversation);return m.get(m.size()-1).content();}
    JsonNode call(int i){return JSON.valueToTree(calls.get(i));}
    void checkNoWrite(){assertNull(outlines.getCurrentAccepted(work));assertTrue(outlines.getHistory(work).isEmpty());}
    void checkDiscussionContext()throws Exception{ checkDiscussionContext("CREATIVE_DISCUSSION"); }
    void checkDiscussionContext(String task)throws Exception{
        var messages=call(1).path("messages");var facts=JSON.readTree(messages.get(0).path("content").asString());
        assertFalse(facts.has("discussionDirection"));
        assertEquals("APPLICATION_DERIVED",facts.path("internalTask").path("source").asString());
        assertEquals(task,facts.path("internalTask").path("kind").asString());
        assertTrue(facts.path("internalTask").path("constraints").toString().contains("不是作者原话"));
        assertFalse(messages.toString().contains(decisionReply));
        assertEquals(2,messages.size());
        assertEquals(conversations.getMessages(work,conversation).size()-2,facts.path("memory").path("currentAuthorMessageIndex").asInt());
        assertEquals(BuiltinPrompt.STUDIO_DISCUSSION.text(),call(1).path("prompt").asString());
        for(int i=0;i<prior.size();i++)assertEquals(prior.get(i).content(),facts.path("memory").path("recent").get(i).path("message").path("content").asString());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void S1_askDetailsUsesDedicatedPlainReplyRegardlessOfToolCapability(boolean supported)throws Exception{
        when(model.supportsToolCalling()).thenReturn(supported);
        fixture("S1");action="ASK_DETAILS";send(scenario("S1").path("message").asString(),"s1");
        assertEquals("COMPLETED",response.path("outcome").asString());assertEquals(PLAIN_REPLY,last());assertEquals(2,calls.size());checkNoWrite();
        assertEquals("PLAIN_DISCUSSION",call(1).path("kind").asString());
        checkDiscussionContext("CREATIVE_CLARIFICATION");
        assertEquals(0,requirements.getSnapshot(work).version());
    }
    @Test void S2_generateGoesToOutlineGeneratorWithoutDiscussionOrAdoption()throws Exception{
        fixture("S2");action="GENERATE_OUTLINE";send(scenario("S2").path("message").asString(),"s2");
        assertEquals("COMPLETED",response.path("outcome").asString());assertEquals(2,calls.size());assertEquals("OUTLINE_GENERATION",call(1).path("kind").asString());
        assertEquals(1,outlines.getHistory(work).size());assertEquals(OUTLINE,outlines.getHistory(work).get(0).content());assertNull(outlines.getCurrentAccepted(work));
        assertTrue(last().contains("供你审阅"));assertEquals(0,requirements.getSnapshot(work).version());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void S3_discussionUsesDedicatedReplyWithOrWithoutTools(boolean supported)throws Exception{
        fixture("S3");when(model.supportsToolCalling()).thenReturn(supported);var text=scenario("S3").path("message").asString();
        send(text,"s3");assertEquals(supported?TOOL_REPLY:PLAIN_REPLY,last());assertEquals(2,calls.size());checkNoWrite();
        checkDiscussionContext();
        var count=conversations.getMessages(work,conversation).size();var before=calls.size();
        String body=JSON.writeValueAsString(new StudioTurnRequest("s3",text,prior.size(),null));
        mvc.perform(post("/works/"+work+"/conversations/"+conversation+"/turns").contentType("application/json").content(body)).andExpect(status().isOk());
        assertEquals(before,calls.size());assertEquals(count,conversations.getMessages(work,conversation).size());
    }
    @Test void S4_followupHistoryIsCarriedToBothDecisionAndDiscussion()throws Exception{
        fixture("S4");send(scenario("S4").path("message").asString(),"s4");assertEquals(2,calls.size());checkDiscussionContext();checkNoWrite();
        var requestMessages=call(0).path("messages");
        assertEquals(2,requestMessages.size());
        var reference=JSON.readTree(requestMessages.get(0).path("content").asString());
        var memory=reference.path("memory");
        assertEquals(prior.size()+1,memory.path("totalMessages").asInt());
        assertEquals(prior.size(),memory.path("currentAuthorMessageIndex").asInt());
        assertEquals(prior.size(),memory.path("recent").size());
        for(int i=0;i<prior.size();i++){
            var entry=memory.path("recent").get(i);
            assertEquals(i,entry.path("messageIndex").asInt());
            assertEquals(JSON.valueToTree(prior.get(i)),entry.path("message"));
        }
        assertEquals(prior.size(),reference.path("currentAuthorMessage").path("messageIndex").asInt());
        assertEquals(scenario("S4").path("message").asString(),requestMessages.get(1).path("content").asString());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void invalidJsonUsesPlainDiscussionRegardlessOfToolCapability(boolean supported)throws Exception{
        fixture("S3");invalid=true;when(model.supportsToolCalling()).thenReturn(supported);send(scenario("S3").path("message").asString(),"bad-json");
        assertEquals("PARTIAL",response.path("outcome").asString());assertEquals("INVALID_DECISION_JSON",response.path("error").path("code").asString());
        assertEquals(PLAIN_REPLY,last());assertEquals(2,calls.size());assertEquals("PLAIN_DISCUSSION",call(1).path("kind").asString());checkNoWrite();
        var facts=JSON.readTree(call(1).path("messages").get(0).path("content").asString());assertEquals("UNVALIDATED_DECISION",facts.path("internalTask").path("kind").asString());
        assertEquals("APPLICATION_DERIVED",facts.path("internalTask").path("source").asString());
        assertTrue(facts.path("internalTask").path("instruction").asString().contains("没有取得可验证"));
    }
    @Test void transportFailureDoesNotTurnIntoDecisionReplyOrExecuteWrites()throws Exception{
        fixture("S3");transport=true;send(scenario("S3").path("message").asString(),"transport");
        assertEquals("FAILED",response.path("outcome").asString());assertEquals("MODEL_TRANSPORT_FAILED",response.path("error").path("code").asString());
        assertEquals(1,calls.size());assertEquals(1,conversations.getMessages(work,conversation).size());checkNoWrite();
    }
    @Test void changeQuestionUsesDecisionReplyAndDoesNotConfirmNewValue()throws Exception{
        fixture("S1");conversations.addUserMessage(work,conversation,"结局团圆");requirements.confirm(work,"ending","团圆",conversation,0);
        var before=requirements.getSnapshot(work);action="ASK_REQUIREMENT_CHANGE";
        send("将结局从团圆改为悬念，先问我确认。","change");assertEquals(1,calls.size());assertTrue(last().startsWith(decisionReply));assertTrue(last().contains("拟确认的要求变更"));
        assertEquals(before,requirements.getSnapshot(work));checkNoWrite();
    }
    @ParameterizedTest @ValueSource(strings={"ASK_DETAILS","DISCUSS"})
    void plainReplyFailureDoesNotPublishClassifierTextAndReplayMakesNoNewCalls(String branch)throws Exception{
        fixture("S3");action=branch;when(model.supportsToolCalling()).thenReturn(false);
        when(model.complete(anyString(),anyList(),anyInt())).thenThrow(new java.io.IOException("offline"));
        String text=scenario("S3").path("message").asString();
        send(text,"reply-failed");
        assertEquals("FAILED",response.path("outcome").asString());
        assertEquals("MODEL_TRANSPORT_FAILED",response.path("error").path("code").asString());
        assertEquals(1,conversations.getMessages(work,conversation).size());checkNoWrite();
        String body=JSON.writeValueAsString(new StudioTurnRequest("reply-failed",text,prior.size(),null));
        mvc.perform(post("/works/"+work+"/conversations/"+conversation+"/turns").contentType("application/json").content(body)).andExpect(status().isOk());
        verify(model,times(1)).completeJson(anyString(),anyList());
        verify(model,times(1)).complete(anyString(),anyList(),anyInt());
        assertEquals(1,conversations.getMessages(work,conversation).size());
    }
    @ParameterizedTest @ValueSource(strings={"length","empty"})
    void incompletePlainRepliesAreNeverSaved(String failure)throws Exception{
        fixture("S3");action="ASK_DETAILS";
        when(model.complete(anyString(),anyList(),anyInt())).thenReturn(
                new ModelCompletion(failure.equals("empty")?"":"partial",failure.equals("length")?"length":"stop",false));
        send("先讨论", "incomplete");
        assertEquals("FAILED",response.path("outcome").asString());
        assertEquals(failure.equals("length")?"OUTPUT_TRUNCATED":"EMPTY_MODEL_OUTPUT",response.path("error").path("code").asString());
        assertEquals(1,conversations.getMessages(work,conversation).size());checkNoWrite();
    }
    @ParameterizedTest @ValueSource(strings={"messages","requirements","outline"})
    void changedBasisDuringClarificationPreventsSavingTheReply(String changed)throws Exception{
        fixture("S3");action="ASK_DETAILS";
        when(model.complete(anyString(),anyList(),anyInt())).thenAnswer(c->{
            switch(changed){
                case "messages" -> conversations.addUserMessage(work,conversation,"新的意见");
                case "requirements" -> requirements.confirm(work,"ending","悬念",conversation,0);
                case "outline" -> outlines.createPending(work,"并发产生的大纲",0);
            }
            return completion("不得保存的旧回复");
        });
        send("结局先讨论悬念", "basis-change");
        assertEquals("FAILED",response.path("outcome").asString());
        assertEquals("BASIS_CHANGED",response.path("error").path("code").asString());
        assertTrue(conversations.getMessages(work,conversation).stream().noneMatch(m->m.role().equals("assistant")));
        assertNull(outlines.getCurrentAccepted(work));
    }
    @Test void plainReplyCarriesApplicationTaskInsteadOfClassifierReply()throws Exception{
        fixture("S3");conversations.addUserMessage(work,conversation,scenario("S3").path("message").asString());
        var result=dialogue.replyWithoutTools(new DialogueContext(works.getById(work),conversation,requirements.getSnapshot(work),outlines.freezeReview(work),conversations.getMessages(work,conversation)),DiscussionTask.CREATIVE_DISCUSSION,()->{});
        assertEquals(PLAIN_REPLY,result);assertEquals(1,calls.size());
        var facts=JSON.readTree(call(0).path("messages").get(0).path("content").asString());assertFalse(facts.has("discussionDirection"));
        assertEquals("CREATIVE_DISCUSSION",facts.path("internalTask").path("kind").asString());
        assertEquals("APPLICATION_DERIVED",facts.path("internalTask").path("source").asString());
        assertFalse(call(0).toString().contains(decisionReply));checkNoWrite();
    }
    @Test void emptyToolCatalogUsesPlainReplyDespiteModelCapability()throws Exception{
        fixture("S3");conversations.addUserMessage(work,conversation,"先讨论");
        var loop=new ToolLoop(model,new ToolLoop.Limits(2,2,1,1024,30000,4096),System::nanoTime);
        var empty=new DialogueAgent(loop,model,List.of());assertFalse(empty.supported());
        var result=empty.respond(new DialogueContext(works.getById(work),conversation,requirements.getSnapshot(work),outlines.freezeReview(work),conversations.getMessages(work,conversation)),DiscussionTask.CREATIVE_DISCUSSION,()->{});
        assertEquals(PLAIN_REPLY,result.text());assertNull(result.trace());assertEquals(1,calls.size());assertEquals("PLAIN_DISCUSSION",call(0).path("kind").asString());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void plainDiscussionChecksBasisBeforeAndAfterModelCall(boolean rejectBefore)throws Exception{
        fixture("S3");conversations.addUserMessage(work,conversation,"先讨论，不改稿。");
        var input=new DialogueContext(works.getById(work),conversation,requirements.getSnapshot(work),outlines.freezeReview(work),conversations.getMessages(work,conversation));
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        var expected=new IllegalStateException("fixed changed basis");
        var actual=assertThrows(IllegalStateException.class,()->dialogue.replyWithoutTools(input,DiscussionTask.CREATIVE_DISCUSSION,()->{
            if(checks.incrementAndGet()==(rejectBefore?1:2))throw expected;
        }));
        assertSame(expected,actual);assertEquals(rejectBefore?0:1,calls.size());
        assertEquals(1,conversations.getMessages(work,conversation).size());checkNoWrite();
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void inputByteLimitAppliesToBothDiscussionPaths(boolean withTools)throws Exception{
        fixture("S3");
        var input=new DialogueContext(works.getById(work),conversation,requirements.getSnapshot(work),outlines.freezeReview(work),List.of(new ChatMessage("user","字".repeat(50000))));
        assertThrows(ToolRunFailure.class,()->{
            if(withTools)dialogue.reply(input,DiscussionTask.CREATIVE_DISCUSSION,()->{});
            else dialogue.replyWithoutTools(input,DiscussionTask.CREATIVE_DISCUSSION,()->{});
        });
        assertTrue(calls.isEmpty());checkNoWrite();
    }
    @AfterEach void record(){
        var row=new LinkedHashMap<String,Object>();row.put("test",testName);row.put("calls",calls);row.put("response",response);
        if(work!=null){row.put("messages",conversations.getMessages(work,conversation));row.put("requirements",requirements.getSnapshot(work));row.put("outlines",outlines.getHistory(work));}
        RECORDS.add(row);
    }
    @AfterAll static void save()throws Exception{
        var p=Path.of("target/diagnosis/captured-paths.json");Files.createDirectories(p.getParent());Files.writeString(p,JSON.writerWithDefaultPrettyPrinter().writeValueAsString(RECORDS));
    }
}
