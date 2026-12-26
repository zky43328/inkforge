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
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;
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
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Tests actual HTTP/service/parser/save behavior; only external transport and disk are substituted. */
class FirstOutlineGenerationHttpTest {
    private static final String GENERATED = "第一幕收到未来来信；第二幕寻找寄信人；第三幕温暖团圆。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkService works = new WorkService();
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    private final MemoryStore store = new MemoryStore();
    private final Transport client = new Transport();
    private OutlineVersionService versions;
    private String work, conversation;

    @BeforeEach void setup() throws Exception {
        work = works.create("退休邮递员收到未来来信").id();
        conversation = conversations.create(work).id();
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        conversations.addUserMessage(work, conversation, "主角是退休邮递员，要温暖的结局。");
        conversations.addAssistantMessage(work, conversation, 1, "信件会改变谁的命运？");
        conversations.addUserMessage(work, conversation, "让他找到失散的亲人。现在请生成待审大纲，不要采用。");
        requirements.confirm(work, "结局", "温暖团圆", conversation, 0);
    }

    @ParameterizedTest @ValueSource(ints={8192,4096})
    void firstOutlineUsesItsOwnConfiguredBudgetAndReplayDoesNotCallAgain(int budget){
        var context=runner();
        if(budget!=8192)context=context.withPropertyValues("deepseek.outline-max-output-tokens="+budget);
        context.run(ctx->{
            var mvc=mvc(ctx);
            for(int i=0;i<2;i++)
                mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("budget",2)))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING_REVIEW"));
            assertEquals(List.of(budget),client.budgets);
            assertEquals(1,store.saves);
            assertNull(versions.getCurrentAccepted(work));
        });
    }
    @ParameterizedTest @ValueSource(ints={0,-1})
    void nonPositiveGenerationBudgetFailsBeforeAnyModelCall(int budget){
        runner().withPropertyValues("deepseek.outline-max-output-tokens="+budget).run(ctx->{
            assertNotNull(ctx.getStartupFailure());
            assertEquals(0,client.calls);
            assertEquals(0,store.saves);
        });
    }

    @Test void generatesFirstPendingFromIdeaRequirementsAndWholeConversationAndReusesResult() {
        runner().run(ctx -> {
            var mvc = mvc(ctx);
            var first = mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("first", 2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1))
                    .andExpect(jsonPath("$.content").value(GENERATED))
                    .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                    .andExpect(jsonPath("$.sourceMessageIndex").value(2)).andReturn().getResponse().getContentAsString();
            assertNull(versions.getCurrentAccepted(work));
            assertEquals(3, conversations.getMessages(work, conversation).size());
            assertEquals(1, store.saves);
            var data = mapper.readTree(client.input.get(0).content());
            assertEquals("退休邮递员收到未来来信", data.path("work").path("idea").asString());
            assertEquals("温暖团圆", data.path("requirements").path("requirements").get(0).path("value").asString());
            assertEquals(2, data.path("memory").path("recent").size());
            assertEquals(2,data.path("currentAuthorMessage").path("messageIndex").asInt());
            assertEquals("user",client.input.get(client.input.size()-1).role());
            assertEquals("信件会改变谁的命运？", data.path("memory").path("recent").get(1).path("message").path("content").asString());
            assertFalse(client.input.toString().contains("OTHER_WORK_SECRET"));
            conversations.addUserMessage(work, conversation, "稍后再审阅");
            for (String id : List.of("first", "alias")) {
                var repeated = mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request(id, 2)))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                assertEquals(mapper.readTree(first), mapper.readTree(repeated));
            }
            assertEquals(1, client.calls);
            assertEquals(1, store.saves);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("first", 3)))
                    .andExpect(status().isConflict());
            // The generated version works with existing explicit adoption API.
            mvc.perform(post("/works/"+work+"/outlines/1/accept")).andExpect(status().isOk());
            assertEquals(1, versions.getCurrentAccepted(work).version());
        });
    }

    @ParameterizedTest @ValueSource(strings = {"message", "requirements", "outline"})
    void staleBasisIsRejectedInsteadOfSavingGeneratedContent(String change) {
        runner().run(ctx -> {
            client.during = () -> {
                switch (change) {
                    case "message" -> conversations.addUserMessage(work, conversation, "新想法");
                    case "requirements" -> requirements.confirm(work, "结局", "开放结局", conversation, 0);
                    case "outline" -> versions.createPending(work, "别人先保存的大纲", 2);
                }
            };
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("stale", 2)))
                    .andExpect(status().isConflict());
            assertTrue(versions.getHistory(work).stream().noneMatch(v -> v.content().equals(GENERATED)));
            assertEquals(change.equals("outline") ? 1 : 0, store.saves);
            assertEquals(1, client.calls);
        });
    }

    @ParameterizedTest @ValueSource(strings = {
            "length", "tool_calls", "blank", "missing-finish", "bad-json", "io", "interrupted"})
    void incompleteOrFailedGenerationNeverPublishesVersionAndFailedIdDoesNotRetry(String scenario) {
        runner().run(ctx -> {
            client.scenario = scenario;
            try {
                for (int i=0; i<2; i++)
                    mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("failed", 2)))
                            .andExpect(status().isBadGateway());
                assertEquals(1, client.calls);
                if (scenario.equals("interrupted")) assertTrue(Thread.currentThread().isInterrupted());
            } finally { Thread.interrupted(); }
            assertTrue(versions.getHistory(work).isEmpty());
            assertEquals(0, store.saves);
            client.scenario = "stop";
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("explicit-retry", 2)))
                    .andExpect(status().isOk());
            assertEquals(2, client.calls);
            assertEquals(1, store.saves);
        });
    }

    @Test void persistenceFailureLeavesNoVersionAndRequiresNewIdForExplicitRetry() {
        runner().run(ctx -> {
            store.fail = true;
            var mvc = mvc(ctx);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("disk", 2)))
                    .andExpect(status().isInternalServerError());
            assertTrue(versions.getHistory(work).isEmpty());
            assertTrue(store.saved.outlines().isEmpty());
            store.fail = false;
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("disk", 2)))
                    .andExpect(status().isInternalServerError());
            assertEquals(1, client.calls);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("retry-disk", 2)))
                    .andExpect(status().isOk());
            assertEquals(1, versions.getHistory(work).size());
        });
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{\"operationId\":\"x\"}",
            "{\"operationId\":\" \",\"sourceMessageIndex\":2}", "{\"operationId\":\"x\",\"sourceMessageIndex\":-1}"})
    void invalidRequestIsRejectedBeforeGeneration(String body) {
        runner().run(ctx -> {
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
            assertEquals(0, client.calls);
        });
    }

    @Test void rejectsOldAssistantMissingSourcesOtherWorksAndExistingOutlines() {
        runner().run(ctx -> {
            var mvc = mvc(ctx);
            for (int source : List.of(0, 1, 8))
                mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("source-"+source, source)))
                        .andExpect(status().isConflict());
            var other = works.create("other").id();
            mvc.perform(post("/works/"+other+"/conversations/"+conversation+"/outline-generation")
                    .contentType(MediaType.APPLICATION_JSON).content(request("ownership", 2)))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/works/"+work+"/conversations/missing/outline-generation")
                    .contentType(MediaType.APPLICATION_JSON).content(request("missing", 2)))
                    .andExpect(status().isNotFound());
            versions.createPending(work, "已有待审稿", 2);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("not-first", 2)))
                    .andExpect(status().isConflict());
            versions.accept(work, 1);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("already-adopted", 2)))
                    .andExpect(status().isConflict());
            assertEquals(0, client.calls);
        });
    }

    @Test void waitDoesNotHoldStateLocksAndDuplicateIsInProgress() {
        runner().run(ctx -> {
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            client.during = () -> {
                started.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            };
            try {
                var waiting = pool.submit(() -> mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON)
                        .content(request("wait", 2))).andReturn().getResponse().getStatus());
                assertTrue(started.await(5, TimeUnit.SECONDS));
                for (String id : List.of("wait", "alias"))
                    mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request(id, 2)))
                            .andExpect(status().isConflict());
                pool.submit(() -> {
                    requirements.confirm(work, "新要求", "新内容", conversation, 0);
                    conversations.addUserMessage(work, conversation, "新消息");
                    versions.createPending(work, "并行人工保存", 2);
                }).get(2, TimeUnit.SECONDS);
                release.countDown();
                assertEquals(409, waiting.get(5, TimeUnit.SECONDS));
                assertEquals(1, client.calls);
            } finally { release.countDown(); pool.shutdownNow(); }
        });
    }

    @Test void generatedFirstVersionFlowsThroughRealV2RevisionAndExplicitAdoption() {
        runner().withUserConfiguration(OutlineReviewConfiguration.class)
                .withPropertyValues("deepseek.outline-intent.enabled=true", "deepseek.outline-intent.schema-version=v2")
                .run(ctx -> {
                    var app = ctx.getBean(OutlineConversationReviewService.class);
                    var mvc = MockMvcBuilders.standaloneSetup(
                            ctx.getBean(com.shinianjava.application.outline.generation.FirstOutlineGenerationController.class),
                            new OutlineConversationReviewController(app))
                            .setControllerAdvice(new GlobalExceptionHandler()).build();
                    mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("flow", 2)))
                            .andExpect(status().isOk());
                    String feedback = "请把第二幕寻找寄信人的过程写得更压抑，但保留温暖结局。";
                    conversations.addUserMessage(work, conversation, feedback);
                    client.routing = routing("REQUEST_OUTLINE_REVISION", 1, 3, feedback, "修改第二幕，保留温暖结局");
                    client.generated = "第一幕来信；第二幕线索中断、几乎放弃；第三幕温暖团圆。";
                    String reviewUrl = "/works/"+work+"/conversations/"+conversation+"/outline-review";
                    mvc.perform(post(reviewUrl).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                                    new ReviewOutlineConversationRequest(1, null, "flow-revise", 3, null))))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.review.changedVersion.version").value(2))
                            .andExpect(jsonPath("$.review.changedVersion.status").value("PENDING_REVIEW"));
                    assertNull(versions.getCurrentAccepted(work));
                    assertEquals(GENERATED, versions.getHistory(work).get(0).content());
                    String adoption = "我已审阅，明确采用第2版大纲。";
                    conversations.addUserMessage(work, conversation, adoption);
                    client.routing = routing("ACCEPT_OUTLINE", 2, 4, adoption, null);
                    mvc.perform(post(reviewUrl).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                                    new ReviewOutlineConversationRequest(2, null, "flow-adopt", 4, null))))
                            .andExpect(status().isOk());
                    assertEquals(2, versions.getCurrentAccepted(work).version());
                    assertEquals(2, client.calls);
                    assertEquals(2, client.routingCalls);
                });
    }

    @Test void refusesNewOperationWhenRegistryIsFullButRetainsExistingReplay() {
        runner().run(ctx -> {
            var app = ctx.getBean(com.shinianjava.application.outline.generation.FirstOutlineGenerationService.class);
            var first = app.generate(work, conversation,
                    new com.shinianjava.application.outline.generation.GenerateFirstOutlineRequest("capacity-0", 2));
            for (int i=1; i<1024; i++)
                assertEquals(first, app.generate(work, conversation,
                        new com.shinianjava.application.outline.generation.GenerateFirstOutlineRequest("capacity-"+i, 2)));
            var rejected = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> app.generate(work, conversation,
                            new com.shinianjava.application.outline.generation.GenerateFirstOutlineRequest("overflow", 2)));
            assertEquals(409, rejected.getStatusCode().value());
            assertEquals(first, app.generate(work, conversation,
                    new com.shinianjava.application.outline.generation.GenerateFirstOutlineRequest("capacity-0", 2)));
            assertEquals(1, client.calls);
            assertEquals(1, store.saves);
        });
    }

    @Test void emptyConversationOrLatestAssistantCannotSupplyAuthorProvenance() {
        runner().run(ctx -> {
            String empty = conversations.create(work).id();
            mvc(ctx).perform(post("/works/"+work+"/conversations/"+empty+"/outline-generation")
                    .contentType(MediaType.APPLICATION_JSON).content(request("empty", 0)))
                    .andExpect(status().isConflict());
            conversations.addAssistantMessage(work, conversation, 3, "还需要确认细节");
            mvc(ctx).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(request("assistant", 3)))
                    .andExpect(status().isConflict());
            assertEquals(0, client.calls);
        });
    }

    private String routing(String type, int version, int index, String quote, String revision) {
        var root = mapper.createObjectNode();
        root.put("schemaVersion","outline-routing-v2").put("status","UNDERSTOOD")
                .put("relation","SINGLE").put("confidence",.95);
        root.putNull("ambiguityCode");
        if (revision == null) root.putNull("revisionRequest"); else root.put("revisionRequest",revision);
        root.putArray("intents").addObject().put("type",type).put("targetRef","outline:"+version)
                .putArray("evidence").addObject().put("messageRef","user:"+index).put("quote",quote);
        return mapper.writeValueAsString(root);
    }

    @TestConfiguration @ComponentScan("com.shinianjava.application.outline.generation")
    static class GenerationWiring {}
    private ApplicationContextRunner runner() {
        works.create("OTHER_WORK_SECRET");
        return new ApplicationContextRunner().withUserConfiguration(GenerationWiring.class)
                .withBean(DeepSeekClient.class, () -> client).withBean(WorkService.class, () -> works)
                .withBean(OutlineVersionService.class, () -> versions)
                .withBean(WorkConversationService.class, () -> conversations)
                .withBean(WorkRequirementService.class, () -> requirements);
    }
    private MockMvc mvc(ApplicationContext ctx) {
        var controllers = new ArrayList<>(ctx.getBeansWithAnnotation(RestController.class).values());
        controllers.add(new OutlineController(versions));
        return MockMvcBuilders.standaloneSetup(controllers.toArray())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    private String url() { return "/works/"+work+"/conversations/"+conversation+"/outline-generation"; }
    private String request(String id, int index) {
        return mapper.writeValueAsString(Map.of("operationId",id,"sourceMessageIndex",index));
    }
    private static class Transport extends DeepSeekClient {
        int calls;
        List<Integer> budgets=new ArrayList<>();
        String scenario = "stop", generated = GENERATED, routing;
        int routingCalls;
        List<ChatMessage> input;
        Runnable during = () -> {};
        Transport() { super("offline-fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) {
            routingCalls++;
            assertNotNull(routing, "首稿不应调用审阅分类器");
            return routing;
        }
        @Override protected String requestCompletion(String prompt, List<ChatMessage> messages)
                throws IOException, InterruptedException { return requestCompletion(prompt,messages,1024); }
        @Override protected String requestCompletion(String prompt,List<ChatMessage> messages,int budget)
                throws IOException,InterruptedException {
            budgets.add(budget);
            calls++;
            input = List.copyOf(messages);
            during.run();
            if (scenario.equals("io")) throw new IOException("offline");
            if (scenario.equals("interrupted")) throw new InterruptedException("offline");
            if (scenario.equals("bad-json")) return "{";
            var root = new ObjectMapper().createObjectNode();
            var choice = root.putArray("choices").addObject();
            if (!scenario.equals("missing-finish"))
                choice.put("finish_reason", scenario.equals("length") || scenario.equals("tool_calls") ? scenario : "stop");
            choice.putObject("message").put("role","assistant")
                    .put("content",scenario.equals("blank") ? " " : generated);
            return new ObjectMapper().writeValueAsString(root);
        }
    }
    private static class MemoryStore implements WritingSnapshotStore {
        int saves;
        boolean fail;
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        public WritingSnapshot load() { return saved; }
        public void save(WritingSnapshot next) throws IOException {
            saves++;
            if (fail) throw new IOException("offline disk failure");
            saved = next;
        }
    }
}
