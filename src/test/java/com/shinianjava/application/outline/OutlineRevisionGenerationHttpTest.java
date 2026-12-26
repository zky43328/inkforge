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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real production wiring, response parser and commit services; external HTTP body and storage are controlled. */
class OutlineRevisionGenerationHttpTest {
    private static final String AUTHOR = "请把第二幕追查过程改得更压抑，但保留温暖结局。";
    private static final String GENERATED = "第一幕：邮递员收到来信。第二幕：线索中断、旧街拆迁，他几乎放弃。第三幕：他找回失散的亲人，温暖收尾。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkService works = new WorkService();
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    private final MemoryStore store = new MemoryStore();
    private final Transport client = new Transport();
    private OutlineVersionService versions;
    private String work, conversation;

    @BeforeEach void setUp() throws Exception {
        work = works.create("退休邮递员收到未来来信").id();
        conversation = conversations.create(work).id();
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work, "已采用大纲：收到来信，找到亲人。", 0);
        versions.accept(work, 1);
        versions.createPending(work, "第一幕：收到来信。第二幕：轻松找到寄信人。第三幕：温暖团圆。", 0);
        conversations.addUserMessage(work, conversation, AUTHOR);
        requirements.confirm(work, "结局", "温暖团圆", conversation, 0);
        client.routing = revise(AUTHOR, 0);
    }

    @ParameterizedTest @ValueSource(ints={8192,4096})
    void completeRevisionUsesConfiguredGenerationBudgetAndStaysPending(int budget){
        var context=runner();
        if(budget!=8192)context=context.withPropertyValues("deepseek.outline-max-output-tokens="+budget);
        context.run(ctx->{
            var app=ctx.getBean(OutlineConversationReviewService.class);
            var accepted=versions.getCurrentAccepted(work);
            var result=app.reviewIdentified(work,conversation,request("revision-budget"));
            assertEquals("PENDING_REVIEW",result.review().changedVersion().status().name());
            assertEquals(accepted,versions.getCurrentAccepted(work));
            assertEquals(List.of(budget),client.budgets);
            app.reviewIdentified(work,conversation,request("revision-budget"));
            assertEquals(1,client.generations);
        });
    }

    @Test void feedbackGeneratesCompletePendingVersionAndRepeatedOperationDoesNotRegenerate() {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            MockMvc mvc = mvc(app);
            int saves = store.saves;
            var accepted = versions.getCurrentAccepted(work);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("generate"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.review.decision.action").value("REVISE"))
                    .andExpect(jsonPath("$.review.changedVersion.version").value(3))
                    .andExpect(jsonPath("$.review.changedVersion.content").value(GENERATED))
                    .andExpect(jsonPath("$.review.changedVersion.status").value("PENDING_REVIEW"))
                    .andExpect(jsonPath("$.review.changedVersion.sourceMessageIndex").value(0))
                    .andExpect(jsonPath("$.assistantMessage").doesNotExist());
            assertEquals(accepted, versions.getCurrentAccepted(work));
            assertEquals(saves+1, store.saves);
            assertEquals(1, conversations.getMessages(work, conversation).size());
            assertEquals(1, client.classifications);
            assertEquals(1, client.generations);
            var first = app.reviewIdentified(work, conversation, request("generate"));
            assertEquals(first, app.reviewIdentified(work, conversation, request("alias")));
            assertEquals(1, client.generations);
            assertEquals(saves+1, store.saves);
            var data = mapper.readTree(client.generatedInput.get(0).content());
            assertEquals(2, data.path("outline").path("version").asInt());
            assertEquals("第一幕：收到来信。第二幕：轻松找到寄信人。第三幕：温暖团圆。",
                    data.path("outline").path("content").asString());
            assertEquals("修改第二幕，保留温暖结局", data.path("revisionRequest").asString());
            assertEquals("温暖团圆", data.path("requirements").path("requirements").get(0).path("value").asString());
            assertEquals(AUTHOR, client.generatedInput.get(client.generatedInput.size()-1).content());
            assertFalse(client.generatedInput.toString().contains("OTHER_WORK_SECRET"));
            var trace = app.routingTraceForOperation(work, conversation, "generate");
            assertEquals(2, trace.modelCalls());
            assertEquals("CREATED_PENDING", trace.execution().outcome());
            assertEquals(client.routing, trace.rawOutput());
            assertTrue(trace.phases().stream().anyMatch(p -> p.phase().equals("REVISION_MODEL_CALL") && p.succeeded()));
            var replay = new com.shinianjava.evaluation.outline.OutlineRoutingReplay()
                    .replay(app.routingSample(work, conversation, trace.traceId()));
            assertEquals(Boolean.TRUE, replay.matchesRecorded());
            assertFalse(replay.executionReplayed());
            assertEquals(1, client.generations);
        });
    }

    @Test void explicitlySuppliedCompleteDraftRetainsExistingCompatibilityPath() {
        runner().run(context -> {
            var result = context.getBean(OutlineConversationReviewService.class).reviewIdentified(work, conversation,
                    new ReviewOutlineConversationRequest(2, "人工提供的完整修订稿", "manual", 0, null));
            assertEquals("人工提供的完整修订稿", result.review().changedVersion().content());
            assertEquals(0, client.generations);
            assertEquals(1, client.classifications);
        });
    }

    @ParameterizedTest @ValueSource(strings = {"message", "requirements", "outline"})
    void changedBasisWhileRevisingCannotSaveOldGeneration(String change) {
        runner().run(context -> {
            client.duringGeneration = () -> {
                switch (change) {
                    case "message" -> conversations.addUserMessage(work, conversation, "我又有新意见");
                    case "requirements" -> requirements.confirm(work, "结局", "保持开放", conversation, 0);
                    case "outline" -> versions.createPending(work, "另一次编辑产生的新稿", 0);
                }
            };
            mvc(context.getBean(OutlineConversationReviewService.class)).perform(post(url())
                    .contentType(MediaType.APPLICATION_JSON).content(json(request("stale"))))
                    .andExpect(status().isConflict());
            assertEquals(change.equals("outline") ? 3 : 2, versions.getHistory(work).size());
            assertEquals(1, versions.getCurrentAccepted(work).version());
            assertEquals(1, client.generations);
            assertTrue(versions.getHistory(work).stream().noneMatch(v -> v.content().equals(GENERATED)));
        });
    }

    @ParameterizedTest @ValueSource(strings = {
            "length", "missing-finish", "unknown-finish", "tool_calls", "stop-with-tools", "blank",
            "missing-content", "invalid-json", "missing-choices", "numeric-text", "duplicate-finish", "trailing-json"})
    void incompleteOrMalformedModelResponseNeverCreatesPendingVersion(String scenario) {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            client.scenario = scenario;
            var before = versions.getHistory(work);
            int saves = store.saves;
            MockMvc mvc = mvc(app);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("invalid"))))
                    .andExpect(status().isBadGateway());
            assertEquals(before, versions.getHistory(work));
            assertEquals(saves, store.saves);
            assertEquals(1, conversations.getMessages(work, conversation).size());
            assertEquals(1, client.generations);
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("invalid"))))
                    .andExpect(status().isBadGateway());
            assertEquals(1, client.generations);
            assertEquals(2, app.routingTraceForOperation(work, conversation, "invalid").modelCalls());
        });
    }

    @ParameterizedTest @ValueSource(strings = {"io", "timeout", "interrupted"})
    void failedTransportDoesNotWriteAndRequiresExplicitNewOperationToRetry(String failure) {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            client.scenario = failure;
            try {
                mvc(app).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("failed"))))
                        .andExpect(status().isBadGateway());
                assertEquals("interrupted".equals(failure), Thread.currentThread().isInterrupted());
                Thread.interrupted();
                assertEquals(2, versions.getHistory(work).size());
                var trace = app.routingTraceForOperation(work, conversation, "failed");
                assertEquals("timeout".equals(failure), trace.execution().timeout());
                assertEquals("interrupted".equals(failure), trace.execution().interrupted());
                client.scenario = "stop";
                assertNotNull(app.reviewIdentified(work, conversation, request("retry")).review().changedVersion());
                assertEquals(2, client.generations);
            } finally { Thread.interrupted(); }
        });
    }

    @Test void failedSaveDoesNotPublishVersionOrResolveQuestion() {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            client.routing = ambiguous();
            var question = app.reviewIdentified(work, conversation, request("question")).clarification();
            conversations.addUserMessage(work, conversation, "只修改第二幕，生成待审稿，保留温暖结局");
            client.routing = revise("只修改第二幕，生成待审稿，保留温暖结局", 1);
            var before = versions.getHistory(work);
            store.fail = true;
            var failed = new ReviewOutlineConversationRequest(2, null, "save-failed", 1, question.id());
            mvc(app).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(failed)))
                    .andExpect(status().isInternalServerError());
            assertEquals(before, versions.getHistory(work));
            assertEquals("WAITING", app.getClarification(work, conversation, question.id()).status().name());
            assertEquals(2, conversations.getMessages(work, conversation).size());
            store.fail = false;
            var result = app.reviewIdentified(work, conversation,
                    new ReviewOutlineConversationRequest(2, null, "save-retry", 1, question.id()));
            assertEquals("RESOLVED", result.clarification().status().name());
            assertEquals(GENERATED, result.review().changedVersion().content());
            assertEquals(1, versions.getCurrentAccepted(work).version());
            var data = mapper.readTree(client.generatedInput.get(0).content());
            assertEquals(AUTHOR, data.path("clarification").path("originalUserMessage").asString());
        });
    }

    @Test void generationWaitDoesNotBlockOtherStateChangesAndDuplicateIsInProgress() {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            client.duringGeneration = () -> {
                started.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            };
            try {
                var pending = pool.submit(() -> app.reviewIdentified(work, conversation, request("waiting")));
                assertTrue(started.await(5, TimeUnit.SECONDS));
                var duplicate = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                        () -> app.reviewIdentified(work, conversation, request("waiting")));
                assertEquals(409, duplicate.getStatusCode().value());
                pool.submit(() -> {
                    requirements.confirm(work, "结局", "新要求", conversation, 0);
                    conversations.addUserMessage(work, conversation, "新消息");
                    versions.createPending(work, "并行编辑", 1);
                }).get(2, TimeUnit.SECONDS);
                release.countDown();
                assertThrows(ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
                assertTrue(versions.getHistory(work).stream().noneMatch(v -> v.content().equals(GENERATED)));
                assertEquals(1, client.generations);
            } finally { release.countDown(); pool.shutdownNow(); }
        });
    }

    private ApplicationContextRunner runner() {
        var other = works.create("OTHER_WORK_SECRET");
        versions.createPending(other.id(), "OTHER_WORK_SECRET", 0);
        return new ApplicationContextRunner().withUserConfiguration(OutlineReviewConfiguration.class)
                .withPropertyValues("deepseek.outline-intent.enabled=true", "deepseek.outline-intent.schema-version=v2")
                .withBean(DeepSeekClient.class, () -> client)
                .withBean(OutlineVersionService.class, () -> versions)
                .withBean(WorkConversationService.class, () -> conversations)
                .withBean(WorkRequirementService.class, () -> requirements);
    }
    private MockMvc mvc(OutlineConversationReviewService app) {
        return MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(app))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    private String url() { return "/works/"+work+"/conversations/"+conversation+"/outline-review"; }
    private ReviewOutlineConversationRequest request(String id) {
        return new ReviewOutlineConversationRequest(2, null, id, 0, null);
    }
    private String json(Object value) { return mapper.writeValueAsString(value); }
    private String revise(String quote, int index) {
        Map<String,Object> value = new HashMap<>(Map.of("schemaVersion","outline-routing-v2","status","UNDERSTOOD","relation","SINGLE",
                "intents",List.of(Map.of("type","REQUEST_OUTLINE_REVISION","targetRef","outline:2",
                        "evidence",List.of(Map.of("messageRef","user:"+index,"quote",quote)))),
                "revisionRequest","修改第二幕，保留温暖结局","confidence",.95));
        value.put("ambiguityCode", null);
        return json(value);
    }
    private String ambiguous() {
        return """
                {"schemaVersion":"outline-routing-v2","status":"AMBIGUOUS",
                 "intents":[{"type":"REQUEST_OUTLINE_REVISION","targetRef":"outline:2",
                   "evidence":[{"messageRef":"user:0","quote":"请把第二幕追查过程改得更压抑，但保留温暖结局。"}]}],
                 "relation":"SINGLE","revisionRequest":null,"ambiguityCode":"MISSING_CONTEXT","confidence":0.8}
                """;
    }
    private static final class Transport extends DeepSeekClient {
        int classifications, generations;
        List<Integer> budgets=new ArrayList<>();
        String routing, scenario = "stop";
        List<ChatMessage> generatedInput;
        Runnable duringGeneration = () -> {};
        Transport() { super("offline-fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) { classifications++; return routing; }
        // The new transport boundary consumes a complete provider response, never a live URL.
        @Override protected String requestCompletion(String prompt, List<ChatMessage> messages) throws IOException, InterruptedException {
            return requestCompletion(prompt,messages,1024);
        }
        @Override protected String requestCompletion(String prompt,List<ChatMessage> messages,int budget) throws IOException,InterruptedException {
            budgets.add(budget);
            generations++;
            generatedInput = List.copyOf(messages);
            duringGeneration.run();
            if (scenario.equals("io")) throw new IOException("offline I/O failure");
            if (scenario.equals("timeout")) throw new HttpTimeoutException("offline timeout");
            if (scenario.equals("interrupted")) throw new InterruptedException("offline interruption");
            if (scenario.equals("invalid-json")) return "{";
            if (scenario.equals("missing-choices")) return "{}";
            var mapper = new ObjectMapper();
            var root = mapper.createObjectNode();
            root.put("id", "offline-completion").put("model", "offline-fake");
            var choice = root.putArray("choices").addObject().put("index", 0);
            if (!scenario.equals("missing-finish")) {
                choice.put("finish_reason", scenario.equals("length") || scenario.equals("tool_calls")
                        ? scenario : scenario.equals("unknown-finish") ? "provider-new-reason" : "stop");
            }
            var message = choice.putObject("message").put("role", "assistant");
            if (scenario.equals("numeric-text")) message.put("content", 123);
            else if (!scenario.equals("missing-content")) message.put("content", scenario.equals("blank") ? "  " : GENERATED);
            if (scenario.equals("tool_calls") || scenario.equals("stop-with-tools"))
                message.putArray("tool_calls").addObject().put("id","call-1").put("type","function")
                        .putObject("function").put("name","save").put("arguments","{}");
            String body = mapper.writeValueAsString(root);
            if (scenario.equals("duplicate-finish"))
                return body.replace("\"finish_reason\":\"stop\"", "\"finish_reason\":\"length\",\"finish_reason\":\"stop\"");
            return scenario.equals("trailing-json") ? body+" {}" : body;
        }
    }
    private static final class MemoryStore implements WritingSnapshotStore {
        int saves;
        boolean fail;
        private WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot next) throws IOException {
            saves++;
            if (fail) throw new IOException("offline save failure");
            saved = next;
        }
    }
}
