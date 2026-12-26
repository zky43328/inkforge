package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.DeepSeekOutlineIntentInterpreter;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实解析、策略、协调与存储，只有模型传输和磁盘为可控替身。 */
class OutlineRoutingV2HttpTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final MemoryStore store = new MemoryStore();
    private final FakeClient client = new FakeClient();
    private Work work;
    private Conversation conversation;
    private WorkConversationService conversations;
    private WorkRequirementService requirements;
    private OutlineVersionService versions;
    private MockMvc mvc;
    private OutlineConversationReviewService application;

    @BeforeEach
    void setUp() throws Exception {
        var works = new WorkService();
        work = works.create("V2 HTTP 测试");
        conversations = new WorkConversationService(works);
        conversation = conversations.create(work.id());
        requirements = new WorkRequirementService(conversations, works);
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work.id(), "第一版", 0);
        versions.createPending(work.id(), "第二版", 0);
        versions.createPending(work.id(), "第三版", 0);
        var service = new OutlineReviewService(new DeepSeekOutlineIntentInterpreter(client),
                new OutlineRoutingPolicy(0.8), versions);
        application = new OutlineConversationReviewService(conversations, versions, service, requirements);
        mvc = MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(application))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void negatedRevisionCanAdoptExactVersionWithoutOldRegexVeto() throws Exception {
        String message = "不用修改，直接采用第3版";
        prepare(message, Type.ACCEPT_OUTLINE, Relation.SINGLE);
        request(null).andExpect(status().isOk())
                .andExpect(jsonPath("$.review.classification.intent").value("ADOPT"))
                .andExpect(jsonPath("$.review.understanding.schemaVersion").value(SCHEMA_VERSION))
                .andExpect(jsonPath("$.review.understanding.intents[0].evidence[0].messageRef").value("user:0"))
                .andExpect(jsonPath("$.review.changedVersion.version").value(3))
                .andExpect(jsonPath("$.review.changedVersion.status").value("ACCEPTED"));
        assertEquals(3, versions.getCurrentAccepted(work.id()).version());
    }

    @Test
    void revisionCreatesPendingFromFullDraftAndDoesNotSaveFeedbackAsOutline() throws Exception {
        prepare("不要采用，先修改结尾", Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE);
        request("第四版完整大纲").andExpect(status().isOk())
                .andExpect(jsonPath("$.review.changedVersion.version").value(4))
                .andExpect(jsonPath("$.review.changedVersion.content").value("第四版完整大纲"))
                .andExpect(jsonPath("$.review.changedVersion.status").value("PENDING_REVIEW"));
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test
    void revisionWithoutCompleteDraftFailsInsteadOfSavingRevisionRequest() throws Exception {
        prepare("请修改结尾", Type.REQUEST_OUTLINE_REVISION, Relation.SINGLE);
        var before = store.saved;
        request(null).andExpect(status().isBadRequest());
        assertSame(before, store.saved);
        assertEquals(3, versions.getHistory(work.id()).size());
    }

    @ParameterizedTest
    @CsvSource({"这样写会不会更好,ASK_ABOUT_OUTLINE,RESPOND", "先不要采用,DEFER_OR_REJECT,NO_CHANGE"})
    void discussionAndDeferralDoNotWriteOrAskAdoptionByDefault(String message, Type type, String action)
            throws Exception {
        prepare(message, type, Relation.SINGLE);
        var before = store.saved;
        request(null).andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value(action))
                .andExpect(jsonPath("$.review.changedVersion").doesNotExist());
        assertSame(before, store.saved);
    }

    @Test
    void confirmedSequentialCaseAsksBeforeGeneratingEvenWhenFullDraftWasSupplied() throws Exception {
        prepare("先修改第二幕，再给我看", Type.REQUEST_OUTLINE_REVISION, Relation.SEQUENTIAL);
        var before = store.saved;
        request("不能保存这个修订稿").andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.action").value("ASK_CONFIRMATION"))
                .andExpect(jsonPath("$.review.decision.reasonCode").value("SEQUENTIAL_REQUEST"));
        assertSame(before, store.saved);
    }

    @Test
    void conflictingAdoptionAndRevisionAsksWithoutEitherWrite() throws Exception {
        String message = "可以采用，但第二幕还得改";
        conversations.addUserMessage(work.id(), conversation.id(), message);
        client.answer = mapper.writeValueAsString(new com.shinianjava.agent.routing.outline.model.OutlineUnderstanding(
                SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(message, Type.ACCEPT_OUTLINE), intent(message, Type.REQUEST_OUTLINE_REVISION)),
                Relation.UNRESOLVED, "修改第二幕", Ambiguity.CONFLICTING_INTENTS, 0.99));
        var before = store.saved;
        request("不能保存的修订稿").andExpect(status().isOk())
                .andExpect(jsonPath("$.review.decision.reasonCode").value("CONFLICTING_INTENTS"));
        assertSame(before, store.saved);
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid-json", "foreign-target", "assistant-evidence", "fabricated-evidence"})
    void invalidOutputIs502WithNoWriteAndNoSemanticClarification(String fault) throws Exception {
        prepare("采用第3版", Type.ACCEPT_OUTLINE, Relation.SINGLE);
        client.answer = switch (fault) {
            case "foreign-target" -> client.answer.replace("outline:3", "outline:999");
            case "assistant-evidence" -> client.answer.replace("user:0", "assistant:0");
            case "fabricated-evidence" -> client.answer.replace("采用第3版", "未说过的授权");
            default -> "这不是JSON";
        };
        var before = store.saved;
        request(null).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("MODEL_OUTPUT_INVALID"));
        assertSame(before, store.saved);
    }

    @Test
    void modelTransportFailureHasDifferentErrorCode() throws Exception {
        prepare("采用第3版", Type.ACCEPT_OUTLINE, Relation.SINGLE);
        client.failure = new ModelCallException("测试传输失败");
        request(null).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("MODEL_CALL_FAILED"));
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"outline", "message", "requirement"})
    void contextChangedDuringModelRequestStillReturns409InsteadOfWriting(String change) throws Exception {
        prepare("采用第3版", Type.ACCEPT_OUTLINE, Relation.SINGLE);
        client.duringCall = () -> {
            switch (change) {
                case "outline" -> versions.createPending(work.id(), "等待期间的第四版", 0);
                case "message" -> conversations.addUserMessage(work.id(), conversation.id(), "我有新要求");
                case "requirement" -> requirements.confirm(work.id(), "ending", "保留悬念", conversation.id(), 0);
                default -> throw new AssertionError(change);
            }
        };
        request(null).andExpect(status().isConflict());
        assertNull(versions.getCurrentAccepted(work.id()));
        assertEquals(change.equals("outline") ? 4 : 3, versions.getHistory(work.id()).size());
    }

    @Test
    void failedSaveDoesNotPublishAcceptedState() throws Exception {
        prepare("采用第3版", Type.ACCEPT_OUTLINE, Relation.SINGLE);
        var before = store.saved;
        store.fail = true;
        request(null).andExpect(status().isInternalServerError());
        assertSame(before, store.saved);
        assertNull(versions.getCurrentAccepted(work.id()));
        assertEquals(3, versions.getLatestPending(work.id()).version());
    }

    @Test
    void bindsActualSourceIndexAndOnlySixPrecedingMessages() throws Exception {
        for (int i = 0; i < 8; i++) {
            conversations.addUserMessage(work.id(), conversation.id(), "前文" + i);
        }
        prepare("采用第3版", Type.ACCEPT_OUTLINE, Relation.SINGLE);
        client.answer = client.answer.replace("user:0", "user:8");
        conversations.addAssistantMessage(work.id(), conversation.id(), 9, "最新助手消息不能成为作者证据");
        request(null).andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceMessageIndex").value(8));
        var sent = mapper.readTree(client.lastInput);
        assertEquals("user:8", sent.get("messageRef").asText());
        assertEquals(6, sent.get("previousMessages").size());
        assertEquals("前文2", sent.get("previousMessages").get(0).get("content").asText());
    }

    @Test
    void concurrentV2AdoptionsOnSameBasisOnlyCommitOnce() throws Exception {
        prepare("采用第3版", Type.ACCEPT_OUTLINE, Relation.SINGLE);
        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        client.duringCall = () -> {
            bothStarted.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("等待模型释放超时");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> application.review(work.id(), conversation.id(), 3, null));
            var second = executor.submit(() -> application.review(work.id(), conversation.id(), 3, null));
            assertTrue(bothStarted.await(5, TimeUnit.SECONDS));
            release.countDown();
            int successes = 0;
            int conflicts = 0;
            for (var future : List.of(first, second)) {
                try {
                    assertNotNull(future.get(5, TimeUnit.SECONDS).review().changedVersion());
                    successes++;
                } catch (ExecutionException e) {
                    var conflict = assertInstanceOf(org.springframework.web.server.ResponseStatusException.class, e.getCause());
                    assertEquals(409, conflict.getStatusCode().value());
                    conflicts++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, conflicts);
            assertEquals(3, versions.getHistory(work.id()).size());
            assertEquals(3, versions.getCurrentAccepted(work.id()).version());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private void prepare(String message, Type type, Relation relation) {
        conversations.addUserMessage(work.id(), conversation.id(), message);
        client.answer = mapper.writeValueAsString(new com.shinianjava.agent.routing.outline.model.OutlineUnderstanding(
                SCHEMA_VERSION, Status.UNDERSTOOD, List.of(intent(message, type)), relation,
                type == Type.REQUEST_OUTLINE_REVISION ? "按作者反馈修改结尾" : null, null, 0.95));
    }

    private Intent intent(String message, Type type) {
        return new Intent(type, "outline:3", List.of(new Evidence("user:0", message)));
    }

    private ResultActions request(String revised) throws Exception {
        return mvc.perform(post("/works/{workId}/conversations/{conversationId}/outline-review",
                work.id(), conversation.id()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(new ReviewOutlineConversationRequest(3, revised))));
    }

    private static final class FakeClient extends DeepSeekClient {
        String answer;
        Runnable duringCall = () -> {};
        RuntimeException failure;
        volatile String lastInput;
        FakeClient() { super("fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) {
            lastInput = messages.get(0).content();
            duringCall.run();
            if (failure != null) throw failure;
            return answer;
        }
    }

    private static final class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        boolean fail;
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot next) throws IOException {
            if (fail) throw new IOException("controlled storage failure");
            saved = next;
        }
    }
}
