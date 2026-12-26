package com.shinianjava.application.outline;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

/** Fixed transport outputs verify execution boundaries, not the model's semantic accuracy. */
class CreativeDiscussionHttpTest {
    private static final String AUTHOR = "其他细节你来定，先出一版大纲。";
    private static final String OUTLINE = "第一幕收到信；第二幕追查旧事；第三幕温暖团圆。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkService works = new WorkService();
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    private final MemoryStore store = new MemoryStore();
    private final Transport model = new Transport();
    private OutlineVersionService versions;
    private String work, conversation;

    @BeforeEach void setup() throws Exception {
        work = works.create("来自未来的信").id();
        conversation = conversations.create(work).id();
        conversations.addUserMessage(work, conversation, "我想要温暖的结局。");
        conversations.addAssistantMessage(work, conversation, 1, "主角与冲突你有偏好吗？");
        conversations.addUserMessage(work, conversation, AUTHOR);
        requirements.confirm(work, "ending", "温暖团圆", conversation, 0);
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        output("GENERATE_OUTLINE");
    }

    @Test void delegatedDetailsGeneratePendingWithoutExtraConfirmationOrConfirmedRequirements() {
        runner().run(ctx -> {
            var before = requirements.getSnapshot(work);
            var mvc = mvc(ctx);
            var first = mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("turn", 2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.decision.action").value("GENERATE_OUTLINE"))
                    .andExpect(jsonPath("$.outline.content").value(OUTLINE))
                    .andExpect(jsonPath("$.outline.version").value(1))
                    .andExpect(jsonPath("$.outline.sourceMessageIndex").value(2))
                    .andExpect(jsonPath("$.outline.status").value("PENDING_REVIEW"))
                    .andExpect(jsonPath("$.assistantMessage").doesNotExist())
                    .andReturn().getResponse().getContentAsString();
            assertNull(versions.getCurrentAccepted(work));
            assertEquals(before, requirements.getSnapshot(work));
            assertEquals(3, conversations.getMessages(work, conversation).size());
            assertEquals(2, model.calls);
            assertEquals(1, store.saves);
            var decisionInput = mapper.readTree(model.inputs.get(0).get(0).content());
            var generationInput = mapper.readTree(model.inputs.get(1).get(0).content());
            assertEquals(decisionInput, generationInput);
            assertEquals("来自未来的信", generationInput.path("work").path("idea").asString());
            assertEquals(2,generationInput.path("memory").path("recent").size());
            assertEquals(2,generationInput.path("currentAuthorMessage").path("messageIndex").asInt());
            assertFalse(generationInput.toString().contains("OTHER_WORK_SECRET"));
            conversations.addUserMessage(work, conversation, "稍后审阅");
            for (String id : List.of("turn", "alias")) {
                var repeated = mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request(id, 2)))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                assertEquals(mapper.readTree(first), mapper.readTree(repeated));
            }
            assertEquals(2, model.calls);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("turn", 3)))
                    .andExpect(status().isConflict());
        });
    }

    @ParameterizedTest @ValueSource(strings={"ASK_DETAILS","ASK_REQUIREMENT_CHANGE","DISCUSS"})
    void nonGenerationOnlyAppendsOneReplyAndNeverChangesRequirements(String action) {
        runner().run(ctx -> {
            output(action);
            var before = requirements.getSnapshot(work);
            var mvc = mvc(ctx);
            for (String id : List.of("ask","ask","alias"))
                mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request(id, 2)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.decision.action").value(action))
                        .andExpect(jsonPath("$.assistantMessage.role").value("assistant"))
                        .andExpect(jsonPath("$.assistantMessage.content").value(org.hamcrest.Matchers.containsString("先确认你希望保留的方向。")))
                        .andExpect(jsonPath("$.outline").doesNotExist());
            assertEquals(1, model.calls);
            assertEquals(0, store.saves);
            assertEquals(4, conversations.getMessages(work, conversation).size());
            assertEquals(before, requirements.getSnapshot(work));
        });
    }

    @ParameterizedTest @ValueSource(strings={"message","requirements","outline"})
    void changingBasisDuringDecisionCannotRecaptureNewContextForGeneration(String change) {
        runner().run(ctx -> {
            model.during = call -> { if (call==1) change(change); };
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("stale", 2)))
                    .andExpect(status().isConflict());
            assertEquals(1, model.calls, "stale decision must not start the writing model");
            assertTrue(versions.getHistory(work).stream().noneMatch(v -> v.content().equals(OUTLINE)));
            assertEquals(change.equals("outline") ? 1 : 0, store.saves);
        });
    }

    @ParameterizedTest @ValueSource(strings={"message","requirements","outline"})
    void changingBasisDuringGenerationCannotSaveOldOutline(String change) {
        runner().run(ctx -> {
            model.during = call -> { if (call==2) change(change); };
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("stale-write", 2)))
                    .andExpect(status().isConflict());
            assertEquals(2, model.calls);
            assertTrue(versions.getHistory(work).stream().noneMatch(v -> v.content().equals(OUTLINE)));
        });
    }

    @ParameterizedTest @ValueSource(strings={"message","requirements","outline"})
    void staleQuestionDoesNotAppendReply(String change) {
        runner().run(ctx -> {
            output("ASK_DETAILS");
            model.during = call -> change(change);
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("stale-ask", 2)))
                    .andExpect(status().isConflict());
            assertEquals(change.equals("message") ? 4 : 3, conversations.getMessages(work, conversation).size());
            assertEquals(1, model.calls);
        });
    }

    @ParameterizedTest @ValueSource(strings={"unknown-action","missing-evidence","bad-evidence",
            "assistant-evidence","unknown-key","blank-reply","duplicate-field","trailing-json",
            "bad-json","length","tool_calls","wrong-schema","generation-with-reply"})
    void malformedDecisionCannotGenerateOrAppend(String scenario) {
        runner().run(ctx -> {
            String raw = decision("GENERATE_OUTLINE");
            switch (scenario) {
                case "unknown-action" -> raw=raw.replace("GENERATE_OUTLINE","DELETE_WORK");
                case "missing-evidence" -> raw=raw.replace("\"evidence\":[{\"messageIndex\":2,\"quote\":\""+AUTHOR+"\"}]","\"evidence\":[]");
                case "bad-evidence" -> raw=raw.replace(AUTHOR,"模型补造的原话");
                case "assistant-evidence" -> raw=raw.replace("\"messageIndex\":2","\"messageIndex\":1");
                case "unknown-key" -> raw=decision("ASK_REQUIREMENT_CHANGE").replace("\"ending\"","\"unknown\"");
                case "blank-reply" -> raw=decision("ASK_DETAILS").replace("先确认你希望保留的方向。"," ");
                case "duplicate-field" -> raw=raw.replace("\"action\":\"GENERATE_OUTLINE\"","\"action\":\"ASK_DETAILS\",\"action\":\"GENERATE_OUTLINE\"");
                case "trailing-json" -> raw=raw+" {}";
                case "bad-json" -> raw="{";
                case "wrong-schema" -> raw=raw.replace("creative-turn-v2","future-schema");
                case "generation-with-reply" -> raw=raw.replace("\"reply\":null","\"reply\":\"先让我问你几个问题\"");
            }
            model.outputs.clear();
            model.outputs.add(provider(raw, scenario.equals("length") || scenario.equals("tool_calls") ? scenario : "stop"));
            for (int i=0;i<2;i++)
                mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("invalid", 2)))
                        .andExpect(status().isBadGateway());
            assertEquals(1, model.calls);
            assertEquals(3, conversations.getMessages(work, conversation).size());
            assertEquals(0, store.saves);
        });
    }

    @ParameterizedTest @ValueSource(strings={"io","length","disk"})
    void writingFailureIsRememberedAndExplicitNewOperationCanRetry(String failure) {
        runner().run(ctx -> {
            if (failure.equals("disk")) store.fail=true;
            else if (failure.equals("length")) {
                model.outputs.removeLast();
                model.outputs.add(provider(OUTLINE,"length"));
            } else model.during=call -> { if (call==2) throw new com.shinianjava.llm.ModelCallException("offline I/O"); };
            var mvc=mvc(ctx);
            int expected=failure.equals("disk") ? 500 : 502;
            for (int i=0;i<2;i++)
                assertEquals(expected,mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON)
                        .content(request("failed", 2))).andReturn().getResponse().getStatus());
            assertEquals(2,model.calls);
            assertTrue(versions.getHistory(work).isEmpty());
            assertEquals(3,conversations.getMessages(work,conversation).size());
            store.fail=false;
            model.during=call -> {};
            output("GENERATE_OUTLINE");
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("explicit-retry", 2)))
                    .andExpect(status().isOk());
            assertEquals(4,model.calls);
            assertEquals(1,versions.getHistory(work).size());
        });
    }

    @Test void rejectsExistingOutlineAndWrongOwnershipBeforeModelCall() {
        runner().run(ctx -> {
            String other=works.create("other").id();
            mvc(ctx).perform(post("/works/"+other+"/conversations/"+conversation+"/creative-turns")
                    .contentType(MediaType.APPLICATION_JSON).content(request("owner",2)))
                    .andExpect(status().isForbidden());
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("old",0)))
                    .andExpect(status().isConflict());
            versions.createPending(work,"已有大纲",2);
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("has-outline",2)))
                    .andExpect(status().isConflict());
            assertEquals(0,model.calls);
        });
    }

    @Test void decisionWaitDoesNotLockAuthorChangesOrDuplicatePaidCalls() {
        runner().run(ctx -> {
            var entered=new CountDownLatch(1);
            var release=new CountDownLatch(1);
            var pool=Executors.newFixedThreadPool(2);
            model.during=call -> {
                entered.countDown();
                try { assertTrue(release.await(5,TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            };
            try {
                var waiting=pool.submit(() -> mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON)
                        .content(request("waiting",2))).andReturn().getResponse().getStatus());
                assertTrue(entered.await(5,TimeUnit.SECONDS));
                for (String id:List.of("waiting","alias"))
                    mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request(id,2)))
                            .andExpect(status().isConflict());
                pool.submit(() -> change("requirements")).get(2,TimeUnit.SECONDS);
                release.countDown();
                assertEquals(409,waiting.get(5,TimeUnit.SECONDS));
                assertEquals(1,model.calls);
            } finally { release.countDown();pool.shutdownNow(); }
        });
    }

    @Test void authorCanAnswerQuestionAndThenReceiveOutlineWithoutAnotherConfirmation() {
        runner().run(ctx -> {
            conversation=conversations.create(work).id();
            String opening="我只有来自未来的信这个灵感，想先聊聊方向。";
            conversations.addUserMessage(work,conversation,opening);
            model.outputs.clear();
            model.outputs.add(provider(decision("ASK_DETAILS",0,opening),"stop"));
            var mvc=mvc(ctx);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("question",0)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.decision.action").value("ASK_DETAILS"));
            String answer="主角是退休邮递员，寻找亲人，悬疑但温暖，其余细节你来定，先给一版。";
            conversations.addUserMessage(work,conversation,answer);
            model.outputs.add(provider(decision("GENERATE_OUTLINE",2,answer),"stop"));
            model.outputs.add(provider(OUTLINE,"stop"));
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("answer",2)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.outline.version").value(1));
            assertEquals(3,model.calls);
            assertEquals(3,conversations.getMessages(work,conversation).size());
            assertEquals(1,store.saves);
        });
    }

    @Test void invalidIdentityAndMissingConversationDoNotCallModel() {
        runner().run(ctx -> {
            var mvc=mvc(ctx);
            for(String body:List.of("{}","{\"operationId\":\"x\"}",
                    "{\"operationId\":\" \",\"sourceMessageIndex\":2}","{\"operationId\":\"x\",\"sourceMessageIndex\":-1}"))
                mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest());
            mvc.perform(post("/works/"+work+"/conversations/missing/creative-turns")
                    .contentType(MediaType.APPLICATION_JSON).content(request("missing",2)))
                    .andExpect(status().isNotFound());
            assertEquals(0,model.calls);
        });
    }

    @Test void boundedRegistryRetainsReplayWhenFull() {
        runner().run(ctx -> {
            output("ASK_DETAILS");
            var app=ctx.getBean(com.shinianjava.application.discussion.creation.CreativeTurnService.class);
            var request=new com.shinianjava.application.discussion.creation.CreativeTurnRequest("alias-0",2);
            var first=app.advance(work,conversation,request);
            for(int i=1;i<1024;i++)
                assertEquals(first,app.advance(work,conversation,
                        new com.shinianjava.application.discussion.creation.CreativeTurnRequest("alias-"+i,2)));
            var overflow=assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> app.advance(work,conversation,
                            new com.shinianjava.application.discussion.creation.CreativeTurnRequest("overflow",2)));
            assertEquals(409,overflow.getStatusCode().value());
            assertEquals(first,app.advance(work,conversation,request));
            assertEquals(1,model.calls);
            assertEquals(4,conversations.getMessages(work,conversation).size());
        });
    }

    @Test void directGenerationDuringDecisionCannotBeReusedToHideChangedOutlineBasis() {
        runner().run(ctx -> {
            model.during=call -> {
                if(call==1)
                    ctx.getBean(com.shinianjava.application.outline.generation.FirstOutlineGenerationService.class)
                            .generate(work,conversation,
                                    new com.shinianjava.application.outline.generation.GenerateFirstOutlineRequest("direct",2));
            };
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("decision-race",2)))
                    .andExpect(status().isConflict());
            assertEquals(2,model.calls, "only understanding and the independent direct generation ran");
            assertEquals(1,versions.getHistory(work).size());
            assertEquals(1,store.saves);
        });
    }

    @ParameterizedTest @ValueSource(strings={"io","interrupted"})
    void decisionTransportFailureDoesNotAppendAndNewIdCanRetry(String failure) {
        runner().run(ctx -> {
            model.transportFailure=failure;
            try {
                mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("transport",2)))
                        .andExpect(status().isBadGateway());
                if(failure.equals("interrupted"))assertTrue(Thread.currentThread().isInterrupted());
            } finally { Thread.interrupted(); }
            assertEquals(1,model.calls);
            assertEquals(0,store.saves);
            assertEquals(3,conversations.getMessages(work,conversation).size());
            model.transportFailure=null;
            output("GENERATE_OUTLINE");
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("retry-transport",2)))
                    .andExpect(status().isOk());
            assertEquals(3,model.calls);
            assertEquals(1,store.saves);
        });
    }

    private void change(String change) {
        switch (change) {
            case "message" -> conversations.addUserMessage(work,conversation,"新意见");
            case "requirements" -> requirements.confirm(work,"ending","开放结局",conversation,0);
            case "outline" -> versions.createPending(work,"另一份大纲",2);
        }
    }
    private void output(String action) {
        model.outputs.clear();
        model.outputs.add(provider(decision(action),"stop"));
        if (action.equals("GENERATE_OUTLINE")) model.outputs.add(provider(OUTLINE,"stop"));
    }
    private String decision(String action) {
        return decision(action,2,AUTHOR);
    }
    private String decision(String action,int source,String quote) {
        var root=mapper.createObjectNode();
        root.put("schemaVersion","creative-turn-v2").put("action",action).put("reason","依据当前作者消息决定下一步");
        if(action.equals("GENERATE_OUTLINE"))root.putNull("reply");
        else root.put("reply","先确认你希望保留的方向。");
        root.putArray("evidence").addObject().put("messageIndex",source).put("quote",quote);
        var keys=root.putArray("requirementKeys");
        if(action.equals("ASK_REQUIREMENT_CHANGE"))keys.add("ending");
        var changes=root.putArray("requirementChanges");
        if(action.equals("ASK_REQUIREMENT_CHANGE"))
            changes.addObject().put("key","ending").put("oldValue","温暖团圆").put("newValue","悲剧").put("sourceQuote",quote);
        return mapper.writeValueAsString(root);
    }
    private String provider(String content,String finish) {
        var root=mapper.createObjectNode();
        root.put("id","offline").put("model","offline");
        root.putArray("choices").addObject().put("finish_reason",finish)
                .putObject("message").put("role","assistant").put("content",content);
        return mapper.writeValueAsString(root);
    }
    @TestConfiguration @ComponentScan(basePackages={
            "com.shinianjava.application.discussion.creation","com.shinianjava.application.outline.generation",
            "com.shinianjava.application.requirement.change"})
    static class Wiring {}
    private ApplicationContextRunner runner() {
        works.create("OTHER_WORK_SECRET");
        return new ApplicationContextRunner().withUserConfiguration(Wiring.class)
                .withBean(DeepSeekClient.class,()->model).withBean(WorkService.class,()->works)
                .withBean(WorkConversationService.class,()->conversations)
                .withBean(WorkRequirementService.class,()->requirements)
                .withBean(OutlineVersionService.class,()->versions);
    }
    private MockMvc mvc(ApplicationContext ctx) {
        var controllers=new ArrayList<>(ctx.getBeansWithAnnotation(RestController.class).values());
        controllers.add(new OutlineController(versions));
        return MockMvcBuilders.standaloneSetup(controllers.toArray())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    private String url(){return "/works/"+work+"/conversations/"+conversation+"/creative-turns";}
    private String request(String id,int source){return mapper.writeValueAsString(Map.of("operationId",id,"sourceMessageIndex",source));}
    private static class Transport extends DeepSeekClient {
        int calls;
        String transportFailure;
        Deque<String> outputs=new ArrayDeque<>();
        List<List<ChatMessage>> inputs=new ArrayList<>();
        IntConsumer during=call -> {};
        Transport(){super("offline",1000);}
        @Override protected String sendCompletionPayload(String body,long timeoutMillis) throws IOException,InterruptedException {
            var wire=new tools.jackson.databind.ObjectMapper().readTree(body);
            var messages=new ArrayList<ChatMessage>();
            for(var message:wire.path("messages")) {
                if(!"system".equals(message.path("role").asString()))
                    messages.add(new ChatMessage(message.path("role").asString(),message.path("content").asString()));
            }
            calls++;inputs.add(List.copyOf(messages));
            if("io".equals(transportFailure))throw new IOException("offline transport");
            if("interrupted".equals(transportFailure))throw new InterruptedException("offline interrupted");
            assertFalse(outputs.isEmpty(),"unexpected model call");
            String response=outputs.removeFirst();
            during.accept(calls);
            return response;
        }
    }
    private static class MemoryStore implements WritingSnapshotStore {
        int saves;boolean fail;
        WritingSnapshot saved=new WritingSnapshot(new StoryDate(Map.of(),Map.of()),Map.of());
        public WritingSnapshot load(){return saved;}
        public void save(WritingSnapshot next) throws IOException {
            saves++;if(fail)throw new IOException("offline disk");saved=next;
        }
    }
}
