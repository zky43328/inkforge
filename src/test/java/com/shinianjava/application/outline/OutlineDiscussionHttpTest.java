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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real production wiring and commit services; only the external model transport is replaced. */
class OutlineDiscussionHttpTest {
    private static final String AUTHOR = "如果解释能说服我再采用。";
    private static final String EXPLANATION = "第二幕让主角隐瞒证据，是为了强化其两难处境。这是对现有大纲的解释，仍等待你明确确认采用。";
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkService works = new WorkService();
    private boolean appendProtected;
    private final WorkConversationService conversations = new WorkConversationService(works) {
        @Override public synchronized ChatMessage addAssistantMessage(String workId, String conversationId,
                                                                      int count, String content) {
            appendProtected = Thread.holdsLock(snapshots);
            return super.addAssistantMessage(workId, conversationId, count, content);
        }
    };
    private final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    private final MemoryStore store = new MemoryStore();
    private final Transport client = new Transport();
    private OutlineVersionService versions;
    private WritingSnapshotService snapshots;
    private String work, conversation;

    @BeforeEach void setUp() throws Exception {
        work = works.create("海边悬疑").id();
        conversation = conversations.create(work).id();
        snapshots = new WritingSnapshotService(store);
        versions = new OutlineVersionService(works, snapshots);
        versions.createPending(work, "第一幕发现信件；第二幕主角隐瞒证据；结尾向妹妹坦白。", 0);
        conversations.addUserMessage(work, conversation, AUTHOR);
        requirements.confirm(work, "基调", "克制且温暖", conversation, 0);
        client.routing = conditional();
    }

    @Test void respondsWithGroundedExplanationAppendsOnceAndWaitsForNewExplicitAdoption() {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            MockMvc mvc = mvc(app);
            var before = versions.getHistory(work);
            int saves = store.saves;
            mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("explain", 0))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.review.decision.action").value("RESPOND"))
                    .andExpect(jsonPath("$.assistantMessage.role").value("assistant"))
                    .andExpect(jsonPath("$.assistantMessage.content").value(EXPLANATION))
                    .andExpect(jsonPath("$.review.changedVersion").doesNotExist());
            mvc.perform(get("/works/{workId}/conversations/{conversationId}/messages", work, conversation))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[1].content").value(EXPLANATION));
            assertEquals(List.of(new ChatMessage("user", AUTHOR), new ChatMessage("assistant", EXPLANATION)),
                    conversations.getMessages(work, conversation));
            assertEquals(before, versions.getHistory(work));
            assertEquals(saves, store.saves);
            assertNull(versions.getCurrentAccepted(work));
            assertEquals(2, client.calls);
            assertTrue(appendProtected, "大纲依据检查与追加解释必须持有同一写作快照锁");
            var payload = mapper.readTree(client.discussionMessages.get(0).content());
            assertEquals(1, payload.path("outline").path("version").asInt());
            assertEquals("第一幕发现信件；第二幕主角隐瞒证据；结尾向妹妹坦白。",
                    payload.path("outline").path("content").asString());
            assertEquals("克制且温暖", payload.path("requirements").path("requirements").get(0).path("value").asString());
            assertEquals(AUTHOR, client.discussionMessages.get(client.discussionMessages.size()-1).content());
            assertFalse(client.discussionMessages.toString().contains("OTHER_WORK_SECRET"));

            var first = app.reviewIdentified(work, conversation, request("explain", 0));
            assertEquals(first, app.reviewIdentified(work, conversation, request("alias", 0)));
            assertEquals(2, client.calls);
            assertEquals(2, conversations.getMessages(work, conversation).size());
            var trace = app.routingTraceForOperation(work, conversation, "explain");
            assertEquals("REPLIED", trace.execution().outcome());
            assertEquals(2, trace.modelCalls());
            assertEquals(client.routing, trace.rawOutput());
            assertTrue(trace.phases().stream().anyMatch(p -> p.phase().equals("DISCUSSION_MODEL_CALL") && p.succeeded()));
            assertEquals(client.routing, app.routingSample(work, conversation, trace.traceId()).rawOutput());

            conversations.addUserMessage(work, conversation, "现在明确采用当前大纲");
            client.routing = single("ACCEPT_OUTLINE", "现在明确采用当前大纲");
            var adopted = app.reviewIdentified(work, conversation, request("adopt", 2));
            assertNotNull(adopted.review().changedVersion());
            assertEquals(3, client.calls);
            assertEquals(3, conversations.getMessages(work, conversation).size());
            assertNotNull(versions.getCurrentAccepted(work));
        });
    }

    @ParameterizedTest @ValueSource(strings = {"message", "requirements", "outline"})
    void changedBasisDuringGenerationRejectsOldExplanation(String change) {
        runner().run(context -> {
            client.duringDiscussion = () -> {
                switch (change) {
                    case "message" -> conversations.addUserMessage(work, conversation, "补充一个新要求");
                    case "requirements" -> requirements.confirm(work, "基调", "冷峻", conversation, 0);
                    case "outline" -> versions.createPending(work, "新大纲", 0);
                }
            };
            mvc(context.getBean(OutlineConversationReviewService.class)).perform(post(url())
                    .contentType(MediaType.APPLICATION_JSON).content(json(request("stale", 0))))
                    .andExpect(status().isConflict());
            assertEquals(2, client.calls);
            assertTrue(conversations.getMessages(work, conversation).stream().noneMatch(m -> m.role().equals("assistant")));
            assertNull(versions.getCurrentAccepted(work));
        });
    }

    @ParameterizedTest @ValueSource(strings = {"io", "timeout", "interrupted", "blank", "null"})
    void failedExplanationLeavesNoPartialReplyAndSameOperationDoesNotRecallModel(String failure) {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            client.failure = failure;
            try {
                MockMvc mvc = mvc(app);
                int saves = store.saves;
                mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("fail", 0))))
                        .andExpect(status().isBadGateway());
                assertEquals(failure.equals("interrupted"), Thread.currentThread().isInterrupted());
                Thread.interrupted();
                mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(json(request("fail", 0))))
                        .andExpect(status().isBadGateway());
                assertEquals(2, client.calls);
                assertEquals(1, conversations.getMessages(work, conversation).size());
                assertEquals(saves, store.saves);
                var trace = app.routingTraceForOperation(work, conversation, "fail");
                assertEquals("FAILED", trace.status().name());
                assertEquals(2, trace.modelCalls());
                assertEquals(failure.equals("timeout"), trace.execution().timeout());
                assertEquals(failure.equals("interrupted"), trace.execution().interrupted());
                client.failure = null;
                var retried = app.reviewIdentified(work, conversation, request("explicit-retry", 0));
                assertEquals("RESPOND", retried.review().decision().action().name());
                assertEquals(4, client.calls);
                assertEquals(2, conversations.getMessages(work, conversation).size());
            } finally { Thread.interrupted(); }
        });
    }

    @ParameterizedTest @ValueSource(strings = {"ASK", "DEFER_OR_REJECT", "ACCEPT_OUTLINE", "REQUEST_OUTLINE_REVISION"})
    void otherActionsDoNotGenerateDiscussion(String type) {
        runner().run(context -> {
            client.routing = type.equals("ASK") ? ambiguous() : single(type, AUTHOR);
            var result = context.getBean(OutlineConversationReviewService.class)
                    .reviewIdentified(work, conversation, request("other", 0));
            assertNotEquals("RESPOND", result.review().decision().action().name());
            assertEquals(1, client.calls);
            assertEquals(1, conversations.getMessages(work, conversation).size());
        });
    }

    @Test void modelWaitHoldsNoStateLocksAndRejectsDuplicateInProgress() {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            client.duringDiscussion = () -> {
                started.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            };
            try {
                var pending = pool.submit(() -> app.reviewIdentified(work, conversation, request("waiting", 0)));
                assertTrue(started.await(5, TimeUnit.SECONDS));
                var duplicate = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                        () -> app.reviewIdentified(work, conversation, request("waiting", 0)));
                assertEquals(409, duplicate.getStatusCode().value());
                pool.submit(() -> {
                    requirements.confirm(work, "基调", "新基调", conversation, 0);
                    conversations.addUserMessage(work, conversation, "新消息");
                    versions.createPending(work, "并行新稿", 1);
                }).get(2, TimeUnit.SECONDS);
                release.countDown();
                assertThrows(ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
                assertEquals(2, client.calls);
                assertTrue(conversations.getMessages(work, conversation).stream().noneMatch(m -> m.role().equals("assistant")));
            } finally { release.countDown(); pool.shutdownNow(); }
        });
    }

    @Test void ordinaryDiscussionAlsoGeneratesWithoutManuscriptChanges() {
        runner().run(context -> {
            client.routing = single("ASK_ABOUT_OUTLINE", AUTHOR);
            int saves = store.saves;
            var result = context.getBean(OutlineConversationReviewService.class)
                    .reviewIdentified(work, conversation, request("ordinary", 0));
            assertEquals("RESPOND", result.review().decision().action().name());
            assertEquals(EXPLANATION, result.assistantMessage().content());
            assertEquals(saves, store.saves);
            assertEquals(2, client.calls);
        });
    }

    @Test void clarificationKeepsRootBeyondHistoryWindowAndResolvesOnlyAfterReplyCommit() {
        runner().run(context -> {
            var app = context.getBean(OutlineConversationReviewService.class);
            client.routing = ambiguous();
            var question = app.reviewIdentified(work, conversation, request("root", 0)).clarification();
            for (int i = 1; i <= 7; i++) {
                String text = "还没想好，补充第"+i+"条";
                conversations.addUserMessage(work, conversation, text);
                client.routing = ambiguous(text);
                question = app.reviewIdentified(work, conversation,
                        new ReviewOutlineConversationRequest(1, null, "question-"+i, i, question.id())).clarification();
            }
            conversations.addUserMessage(work, conversation, "只解释第二幕为何隐瞒证据，暂不采用");
            client.routing = single("ASK_ABOUT_OUTLINE", "只解释第二幕为何隐瞒证据，暂不采用");
            client.failure = "io";
            var failed = new ReviewOutlineConversationRequest(1, null, "answer-fails", 8, question.id());
            assertThrows(com.shinianjava.llm.ModelCallException.class,
                    () -> app.reviewIdentified(work, conversation, failed));
            assertEquals("WAITING", app.getClarification(work, conversation, question.id()).status().name());
            assertEquals(9, conversations.getMessages(work, conversation).size());

            client.failure = null;
            var reply = app.reviewIdentified(work, conversation,
                    new ReviewOutlineConversationRequest(1, null, "answer-retry", 8, question.id()));
            assertEquals("RESOLVED", reply.clarification().status().name());
            assertEquals(EXPLANATION, reply.assistantMessage().content());
            var data = mapper.readTree(client.discussionMessages.get(0).content());
            assertEquals(8, data.path("memory").path("recent").size());
            assertFalse(data.has("messages"));
            assertEquals(8,data.path("memory").path("currentAuthorMessageIndex").asInt());
            assertEquals(AUTHOR, data.path("clarification").path("originalUserMessage").asString());
            assertNull(versions.getCurrentAccepted(work));
        });
    }

    private ApplicationContextRunner runner() {
        // Unrelated work must never enter the explanation input.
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
        return MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(app),
                        new com.shinianjava.conversation.controller.WorkConversationController(conversations))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    private String url() { return "/works/"+work+"/conversations/"+conversation+"/outline-review"; }
    private ReviewOutlineConversationRequest request(String id, int index) {
        return new ReviewOutlineConversationRequest(1, "完整修订稿", id, index, null);
    }
    private String json(Object value) { return mapper.writeValueAsString(value); }
    private String conditional() {
        return """
                {"schemaVersion":"outline-routing-v2","status":"UNDERSTOOD",
                 "intents":[{"type":"ASK_ABOUT_OUTLINE","targetRef":"outline:1","evidence":[{"messageRef":"user:0","quote":"如果解释能说服我再采用。"}]},
                            {"type":"ACCEPT_OUTLINE","targetRef":"outline:1","evidence":[{"messageRef":"user:0","quote":"如果解释能说服我再采用。"}]}],
                 "relation":"CONDITIONAL","revisionRequest":null,"ambiguityCode":null,"confidence":0.95}
                """;
    }
    private String single(String type, String quote) {
        Map<String, Object> value = new HashMap<>(Map.of("schemaVersion","outline-routing-v2","status","UNDERSTOOD",
                "intents",List.of(Map.of("type",type,"targetRef","outline:1","evidence",
                        List.of(Map.of("messageRef","user:"+(conversations.getMessages(work, conversation).size()-1),"quote",quote)))),
                "relation","SINGLE","confidence",.95));
        value.put("revisionRequest", type.equals("REQUEST_OUTLINE_REVISION") ? "修改第二幕" : null);
        value.put("ambiguityCode", null);
        return json(value);
    }
    private String ambiguous() {
        return ambiguous(AUTHOR);
    }
    private String ambiguous(String quote) {
        var value = mapper.createObjectNode();
        value.put("schemaVersion", "outline-routing-v2").put("status", "AMBIGUOUS")
                .put("relation", "UNRESOLVED").putNull("revisionRequest")
                .put("ambiguityCode", "MISSING_CONTEXT").put("confidence", .8);
        value.putArray("intents").addObject().put("type", "UNKNOWN").putNull("targetRef")
                .putArray("evidence").addObject()
                .put("messageRef", "user:"+(conversations.getMessages(work, conversation).size()-1)).put("quote", quote);
        return json(value);
    }
    private static final class Transport extends DeepSeekClient {
        int calls;
        String routing, failure;
        List<ChatMessage> discussionMessages;
        Runnable duringDiscussion = () -> {};
        Transport() { super("offline-fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) throws IOException, InterruptedException {
            calls++;
            if (prompt.contains("outline-routing-v2")) return routing;
            discussionMessages = List.copyOf(messages);
            duringDiscussion.run();
            if ("io".equals(failure)) throw new IOException("offline transport failure");
            if ("timeout".equals(failure)) throw new HttpTimeoutException("offline timeout");
            if ("interrupted".equals(failure)) throw new InterruptedException("offline interruption");
            if ("null".equals(failure)) return null;
            return "blank".equals(failure) ? "  " : EXPLANATION;
        }
    }
    private static final class MemoryStore implements WritingSnapshotStore {
        int saves;
        private WritingSnapshot value = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        @Override public WritingSnapshot load() { return value; }
        @Override public void save(WritingSnapshot next) { value = next; saves++; }
    }
}
