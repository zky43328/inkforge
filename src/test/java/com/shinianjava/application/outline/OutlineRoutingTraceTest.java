package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.evaluation.outline.OutlineRoutingReplay;
import com.shinianjava.llm.*;
import com.shinianjava.runtime.routing.OutlineRoutingTrace;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OutlineRoutingTraceTest {
    static final String VALID = """
        {"schemaVersion":"outline-routing-v2","status":"UNDERSTOOD",
         "intents":[{"type":"ACCEPT_OUTLINE","targetRef":"outline:1",
          "evidence":[{"messageRef":"user:0","quote":"采用第一版"}]}],
         "relation":"SINGLE","revisionRequest":null,"ambiguityCode":null,"confidence":0.95}
        """;
    WorkService works;
    Work work;
    WorkConversationService conversations;
    Conversation conversation;
    WorkRequirementService requirements;
    MemoryStore store;
    OutlineVersionService versions;
    OutlineConversationReviewService service;
    String raw;
    Runnable duringCall;
    IOException transportFailure;
    AtomicInteger calls;

    @BeforeEach void setup() throws Exception {
        works = new WorkService(); work = works.create("trace fixture");
        conversations = new WorkConversationService(works); conversation = conversations.create(work.id());
        conversations.addUserMessage(work.id(), conversation.id(), "采用第一版");
        requirements = new WorkRequirementService(conversations, works);
        store = new MemoryStore(); versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        versions.createPending(work.id(), "原大纲全文", 0);
        raw = VALID; calls = new AtomicInteger();
        var client = new DeepSeekClient("controlled-model", 1234) {
            @Override public String chat(String prompt, List<ChatMessage> messages) throws IOException {
                calls.incrementAndGet();
                if (duringCall != null) duringCall.run();
                if (transportFailure != null) throw transportFailure;
                return raw;
            }
        };
        service = new OutlineConversationReviewService(conversations, versions,
                new OutlineReviewService(new DeepSeekOutlineIntentInterpreter(client), new OutlineRoutingPolicy(0.8), versions), requirements);
    }

    @Test void recordsExactInputDecisionExecutionAndKnownConfigurationWithoutInventingUsage() {
        var result = review("op");
        var trace = service.routingTrace(work.id(), conversation.id(), result.routingTraceId());
        assertEquals("SUCCEEDED", trace.status().name());
        assertEquals("op", trace.operationId());
        assertEquals("采用第一版", trace.input().userMessage());
        assertEquals("原大纲全文", trace.input().currentOutline());
        assertEquals(0, trace.basis().requirementVersion());
        assertEquals(1, trace.basis().messageCount());
        assertEquals("OUTLINE_REVIEW", trace.selection().stage());
        assertEquals(5, trace.selection().candidates().size());
        assertEquals("previous-six-i03-1", trace.selection().contextSelectorVersion());
        assertEquals("controlled-model", trace.metadata().model());
        assertEquals(1234, trace.metadata().requestTimeoutMillis());
        assertEquals(1024, trace.metadata().maxOutputTokens());
        assertEquals(64, trace.metadata().promptSha256().length());
        assertEquals("ACCEPT_OUTLINE", trace.understanding().intents().get(0).type().name());
        assertEquals("ADOPT", trace.decision().action().name());
        assertEquals("ADOPTED", trace.execution().outcome());
        assertEquals(1, trace.execution().changedVersion());
        assertEquals(VALID, trace.rawOutput());
        assertEquals(1, trace.modelCalls());
        assertNull(trace.usage().inputTokens());
        assertNull(trace.usage().cost());
        assertTrue(trace.phases().stream().allMatch(p -> p.elapsedNanos() >= 0));
        assertEquals(Set.of("MODEL_CALL", "PARSE_VALIDATE", "POLICY", "COMMIT"),
                trace.phases().stream().map(p -> p.phase()).collect(java.util.stream.Collectors.toSet()));
        assertThrows(UnsupportedOperationException.class, () -> trace.phases().clear());
    }

    @Test void duplicateAndSameSourceAliasReturnOriginalTraceWithoutAnotherModelAttempt() {
        var first = review("op");
        assertEquals(first, review("op"));
        assertEquals(first, review("alias"));
        assertEquals(first.routingTraceId(), service.routingTraceForOperation(work.id(), conversation.id(), "alias").traceId());
        assertEquals(1, calls.get());
    }

    @Test void exportedRawReplayDoesNotCallModelOrSaveEvenWhenRecordedDecisionAdopts() {
        var first = review("op");
        int saves = store.saves;
        var replay = new OutlineRoutingReplay().replay(service.routingSample(work.id(), conversation.id(), first.routingTraceId()));
        assertEquals("REPLAYED", replay.status());
        assertEquals("RAW_PARSE_AND_POLICY", replay.mode());
        assertEquals(Boolean.TRUE, replay.matchesRecorded());
        assertEquals("ADOPT", replay.decision().action().name());
        assertFalse(replay.executionReplayed());
        assertEquals(1, calls.get());
        assertEquals(saves, store.saves);
        assertEquals(1, versions.getHistory(work.id()).size());
    }

    @Test void malformedOutputHasParseFailureRatherThanBusinessClarificationAndIsReplayable() {
        raw = "not-json";
        assertThrows(OutlineModelOutputException.class, () -> review("bad-json"));
        var trace = service.routingTraceForOperation(work.id(), conversation.id(), "bad-json");
        assertEquals("FAILED", trace.status().name());
        assertEquals("MODEL_OUTPUT_INVALID", trace.execution().errorCode());
        assertNull(trace.decision());
        assertTrue(trace.phases().stream().anyMatch(p -> p.phase().equals("PARSE_VALIDATE") && !p.succeeded()));
        var replay = new OutlineRoutingReplay().replay(service.routingSample(work.id(), conversation.id(), trace.traceId()));
        assertEquals("OUTPUT_INVALID", replay.status());
        assertEquals(Boolean.TRUE, replay.matchesRecorded());
        assertEquals(1, calls.get());
    }

    @Test void timeoutHasNoRawOutputAndReplayDoesNotRetryModel() {
        transportFailure = new HttpTimeoutException("controlled private message");
        assertThrows(ModelCallException.class, () -> review("timeout"));
        var trace = service.routingTraceForOperation(work.id(), conversation.id(), "timeout");
        assertEquals("MODEL_CALL_FAILED", trace.execution().errorCode());
        assertTrue(trace.execution().timeout());
        assertFalse(trace.rawOutputCaptured());
        var replay = new OutlineRoutingReplay().replay(service.routingSample(work.id(), conversation.id(), trace.traceId()));
        assertEquals("NOT_REPLAYABLE", replay.status());
        assertEquals(1, calls.get());
    }

    @ParameterizedTest @ValueSource(strings = {"messages", "requirements", "outline", "save"})
    void distinguishesProposedAdoptionFromFailureToExecute(String change) {
        duringCall = () -> {
            switch (change) {
                case "messages" -> conversations.addUserMessage(work.id(), conversation.id(), "新意见");
                case "requirements" -> requirements.confirm(work.id(), "ending", "温暖", conversation.id(), 0);
                case "outline" -> versions.createPending(work.id(), "新稿", 0);
                case "save" -> store.fail = true;
            }
        };
        assertThrows(RuntimeException.class, () -> review("failed-commit"));
        var trace = service.routingTraceForOperation(work.id(), conversation.id(), "failed-commit");
        assertEquals("ADOPT", trace.decision().action().name());
        assertEquals("FAILED", trace.execution().outcome());
        assertEquals(change.equals("save") ? "SAVE_FAILED" : "CONFLICT", trace.execution().errorCode());
        assertNull(trace.execution().changedVersion());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void rejectsOtherConversationAndUnknownTrace() {
        var first = review("op");
        var other = conversations.create(work.id());
        assertStatus(404, () -> service.routingTrace(work.id(), other.id(), first.routingTraceId()));
        assertStatus(404, () -> service.routingTrace(work.id(), conversation.id(), "missing"));
        var foreign = works.create("foreign");
        assertStatus(403, () -> service.routingTrace(foreign.id(), conversation.id(), first.routingTraceId()));
    }

    @Test void inFlightSnapshotIsReadableAndExportWaitsForCompletion() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        duringCall = () -> {
            started.countDown();
            try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
        };
        var pool = Executors.newSingleThreadExecutor();
        try {
            var future = pool.submit(() -> review("running"));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var trace = service.routingTraceForOperation(work.id(), conversation.id(), "running");
            assertEquals("RUNNING", trace.status().name());
            assertStatus(409, () -> service.routingSample(work.id(), conversation.id(), trace.traceId()));
            release.countDown();
            assertEquals(trace.traceId(), future.get(5, TimeUnit.SECONDS).routingTraceId());
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test void oversizedRawOutputIsBoundedAndNotAdvertisedAsExactReplay() {
        raw = "x".repeat(40000);
        assertThrows(OutlineModelOutputException.class, () -> review("large-output"));
        var trace = service.routingTraceForOperation(work.id(), conversation.id(), "large-output");
        assertTrue(trace.rawOutputTruncated());
        assertEquals(32769, trace.rawOutput().length());
        assertEquals("NOT_REPLAYABLE", new OutlineRoutingReplay().replay(
                service.routingSample(work.id(), conversation.id(), trace.traceId())).status());
    }

    @Test void explicitRetryAfterFailureHasNewTraceAndEachModelAttemptIsCounted() {
        raw = "not-json";
        assertThrows(OutlineModelOutputException.class, () -> review("first-failed"));
        var failed = service.routingTraceForOperation(work.id(), conversation.id(), "first-failed");
        assertThrows(OutlineModelOutputException.class, () -> review("first-failed"));
        raw = VALID;
        var successful = review("explicit-retry");
        assertNotEquals(failed.traceId(), successful.routingTraceId());
        var summary = service.routingSummary(work.id(), conversation.id());
        assertEquals(2, summary.operations()); assertEquals(2, summary.observedModelCalls());
        assertEquals(1, summary.failed()); assertEquals(1, summary.succeeded());
        assertEquals(2, calls.get());
    }

    @Test void replayOfConflictRechecksDecisionButDoesNotPretendToReexecuteCommit() {
        duringCall = () -> conversations.addUserMessage(work.id(), conversation.id(), "新意见");
        assertThrows(ResponseStatusException.class, () -> review("conflict"));
        var trace = service.routingTraceForOperation(work.id(), conversation.id(), "conflict");
        var result = new OutlineRoutingReplay().replay(service.routingSample(work.id(), conversation.id(), trace.traceId()));
        assertEquals("REPLAYED", result.status());
        assertEquals(Boolean.TRUE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void clarificationTraceIncludesBoundQuestionAndActualCurrentAnswer() {
        raw = VALID.replace("ACCEPT_OUTLINE", "REQUEST_OUTLINE_REVISION").replace("SINGLE", "SEQUENTIAL")
                .replace("\"revisionRequest\":null", "\"revisionRequest\":\"修改第二幕\"");
        var first = review("ask");
        var trace = service.routingTrace(work.id(), conversation.id(), first.routingTraceId());
        assertEquals("ASK_CONFIRMATION", trace.decision().action().name());
        assertEquals("NO_WRITE", trace.execution().outcome());
        conversations.addUserMessage(work.id(), conversation.id(), "好");
        raw = VALID.replace("ACCEPT_OUTLINE", "REQUEST_OUTLINE_REVISION").replace("user:0", "user:1")
                .replace("采用第一版", "好").replace("\"revisionRequest\":null", "\"revisionRequest\":\"修改第二幕\"");
        var second = service.reviewIdentified(work.id(), conversation.id(),
                new ReviewOutlineConversationRequest(1, "完整修订稿", "answer", 1, first.clarification().id()));
        var answered = service.routingTrace(work.id(), conversation.id(), second.routingTraceId());
        assertEquals(first.clarification().id(), answered.input().clarification().id());
        assertEquals("好", answered.input().userMessage());
        assertEquals("CREATED_PENDING", answered.execution().outcome());
        assertEquals(2, answered.execution().changedVersion());
        assertNull(versions.getCurrentAccepted(work.id()));
    }

    @Test void nullModelOutputIsCapturedAsAnActualParseFailureNotMissingTransportOutput() {
        raw = null;
        assertThrows(OutlineModelOutputException.class, () -> review("null-output"));
        var trace = service.routingTraceForOperation(work.id(), conversation.id(), "null-output");
        assertTrue(trace.rawOutputCaptured());
        assertNull(trace.rawOutput());
        assertEquals("OUTPUT_INVALID", new OutlineRoutingReplay().replay(service.routingSample(work.id(), conversation.id(), trace.traceId())).status());
    }

    @Test void interruptionIsRecordedWhilePreservingCallerInterruptFlag() {
        var client = new DeepSeekClient("fake", 1000) {
            @Override public String chat(String prompt, List<ChatMessage> messages) throws InterruptedException {
                throw new InterruptedException("controlled interrupt");
            }
        };
        service = new OutlineConversationReviewService(conversations, versions,
                new OutlineReviewService(new DeepSeekOutlineIntentInterpreter(client), new OutlineRoutingPolicy(0.8), versions), requirements);
        try {
            assertThrows(ModelCallException.class, () -> review("interrupt"));
            assertTrue(Thread.currentThread().isInterrupted());
            var trace = service.routingTraceForOperation(work.id(), conversation.id(), "interrupt");
            assertTrue(trace.execution().interrupted());
            assertFalse(trace.execution().timeout());
        } finally { Thread.interrupted(); }
    }

    OutlineConversationReviewResult review(String id) {
        return service.reviewIdentified(work.id(), conversation.id(), new ReviewOutlineConversationRequest(1, null, id, 0, null));
    }
    static void assertStatus(int code, Runnable action) {
        assertEquals(code, assertThrows(ResponseStatusException.class, action::run).getStatusCode().value());
    }
    static class MemoryStore implements WritingSnapshotStore {
        WritingSnapshot saved = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        int saves; boolean fail;
        @Override public WritingSnapshot load() { return saved; }
        @Override public void save(WritingSnapshot value) throws IOException {
            if (fail) throw new IOException("controlled private content");
            saves++; saved = value;
        }
    }
}
