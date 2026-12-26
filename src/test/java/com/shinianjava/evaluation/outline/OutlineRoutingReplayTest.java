package com.shinianjava.evaluation.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.runtime.routing.*;
import com.shinianjava.writing.outline.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;

class OutlineRoutingReplayTest {
    @TempDir Path directory;
    private final ObjectMapper mapper = new ObjectMapper();
    private final OutlineRoutingReplay replay = new OutlineRoutingReplay();

    @Test void exportedSampleRoundTripsThroughUtf8FileWithoutAnyWorkOrModelService() throws Exception {
        var sample = sample();
        Path file = directory.resolve("sample.json");
        Files.writeString(file, mapper.writeValueAsString(sample), StandardCharsets.UTF_8);
        var result = replay.replay(OutlineRoutingReplay.readSample(Files.readString(file, StandardCharsets.UTF_8)));
        assertEquals("REPLAYED", result.status());
        assertEquals("UNDERSTANDING_AND_POLICY", result.mode());
        assertEquals(Boolean.TRUE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
    }
    @Test void shippedSyntheticDemoCanBeReplayedWithoutAnyApiKeyOrManuscript() throws Exception {
        try (var stream = getClass().getResourceAsStream("/outline-routing-replay-demo.json")) {
            assertNotNull(stream);
            var result = replay.replay(OutlineRoutingReplay.readSample(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
            assertEquals("RAW_PARSE_AND_POLICY", result.mode());
            assertEquals(Boolean.TRUE, result.matchesRecorded());
            assertFalse(result.executionReplayed());
        }
    }
    @ParameterizedTest @ValueSource(strings = {"sampleVersion", "policyVersion"})
    void refusesUnknownVersionsInsteadOfPretendingToReproduceHistoricalCode(String field) {
        String json = mapper.writeValueAsString(sample());
        var tree = (tools.jackson.databind.node.ObjectNode) mapper.readTree(json);
        tree.put(field, "future-version");
        assertThrows(IllegalArgumentException.class, () -> replay.replay(OutlineRoutingReplay.readSample(tree.toString())));
    }
    @Test void refusesUnknownCatalogOrContextSelectionVersion() {
        for (String field : List.of("catalogVersion", "contextSelectorVersion")) {
            var tree = mapper.readTree(mapper.writeValueAsString(sample()));
            ((tools.jackson.databind.node.ObjectNode) tree.get("selection")).put(field, "future-version");
            assertThrows(IllegalArgumentException.class, () -> replay.replay(OutlineRoutingReplay.readSample(tree.toString())));
        }
    }
    @Test void alteredThresholdIsAnExplicitComparisonAndNotProofOfMatchingHistory() {
        var tree = (tools.jackson.databind.node.ObjectNode) mapper.readTree(mapper.writeValueAsString(sample()));
        tree.put("minimumConfidence", 0.99);
        var result = replay.replay(OutlineRoutingReplay.readSample(tree.toString()));
        assertEquals("ASK_CONFIRMATION", result.decision().action().name());
        assertEquals(Boolean.FALSE, result.matchesRecorded());
    }
    @Test void understandingOnlyReplayStillChecksCurrentAuthorEvidence() {
        var tree = mapper.readTree(mapper.writeValueAsString(sample()));
        var evidence = (tools.jackson.databind.node.ObjectNode) tree.get("recordedUnderstanding").get("intents").get(0).get("evidence").get(0);
        evidence.put("messageRef", "assistant:0");
        var result = replay.replay(OutlineRoutingReplay.readSample(tree.toString()));
        assertEquals("OUTPUT_INVALID", result.status());
        assertEquals(Boolean.FALSE, result.matchesRecorded());
    }
    @Test void rejectsAdditionalFieldsDuplicateKeysTrailingValuesAndOversizedSample() {
        String valid = mapper.writeValueAsString(sample());
        for (String json : List.of(valid + "{}", "{\"sampleVersion\":\"x\"," + valid.substring(1),
                valid.substring(0, valid.length() - 1) + ",\"execute\":true}", "x".repeat(2_000_001))) {
            assertThrows(IllegalArgumentException.class, () -> OutlineRoutingReplay.readSample(json));
        }
    }

    @Test void historicalDecoderKeepsRecordedIncompleteRevisionFailure() throws Exception {
        var sample = incompleteRevisionSample("outline-json-v2-decoder-1");
        var result = replay.replay(sample);
        assertEquals("OUTPUT_INVALID", result.status());
        assertEquals("MODEL_OUTPUT_INVALID", result.errorCode());
        assertEquals(Boolean.TRUE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
    }

    @Test void explicitNewDecoderComparisonAsksButDoesNotRewriteHistoricalFailure() throws Exception {
        var result = replay.replay(incompleteRevisionSample("outline-json-v2-decoder-2"));
        assertEquals("REPLAYED", result.status());
        assertEquals("ASK_CONFIRMATION", result.decision().action().name());
        assertEquals(Boolean.FALSE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
    }

    @Test void unknownDecoderCannotSilentlyUseCurrentRules() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> replay.replay(incompleteRevisionSample("future-decoder")));
    }

    @Test void oldPolicyReproducesHistoricalMultipleTargetQuestionExactly() {
        var result = replay.replay(multipleTargetPolicySample("outline-policy-i04-1"));
        assertEquals("REPLAYED", result.status());
        assertEquals(Boolean.TRUE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
    }

    @Test void explicitNewPolicyKeepsOriginalRequestAndIsMarkedDifferentFromOldQuestion() {
        var result = replay.replay(multipleTargetPolicySample("outline-policy-i06-2"));
        assertEquals("ASK_CONFIRMATION", result.decision().action().name());
        assertTrue(result.decision().message().contains("第一版的开头和第二版的结局都要修改。"));
        assertEquals(Boolean.FALSE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
    }

    @Test void legacyPoliciesKeepTheirConditionalDiscussionQuestion() {
        for (String version : List.of("outline-policy-i04-1", "outline-policy-i06-2")) {
            var result = replay.replay(conditionalDiscussionSample(version));
            assertEquals("ASK_CONFIRMATION", result.decision().action().name());
            assertEquals(Boolean.TRUE, result.matchesRecorded());
            assertFalse(result.executionReplayed());
        }
    }

    @Test void currentPolicyDiscussionComparisonDoesNotReplayAdoption() {
        var result = replay.replay(conditionalDiscussionSample("outline-policy-i06-3"));
        assertEquals("RESPOND", result.decision().action().name());
        assertEquals(Boolean.FALSE, result.matchesRecorded());
        assertFalse(result.executionReplayed());
    }

    @Test void rejectionQuestionChangesOnlyWithExplicitNewPolicy() {
        String message = "我是在让角色说“采用第二版大纲”，我自己不采用。";
        var input = new OutlineRoutingInput("第二版", 2, List.of(1, 2), "user:0", message, List.of());
        var understanding = new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(new Intent(Type.DEFER_OR_REJECT, "outline:2", List.of(new Evidence("user:0", "我自己不采用"))),
                        new Intent(Type.UNKNOWN, null, List.of(new Evidence("user:0", "我是在让角色说")))),
                Relation.UNRESOLVED, null, Ambiguity.UNSPECIFIED, .8);
        var old = new OutlineAdoptionDecision(OutlineAdoptionAction.ASK_CONFIRMATION,
                "这条反馈还有不明确的地方，请说明希望讨论、修改还是采用哪一版。", "UNSPECIFIED");
        for (String version : List.of("outline-policy-i06-2", "outline-policy-i06-3")) {
            var sample = new OutlineRoutingReplaySample(OutlineRoutingReplaySample.VERSION, "quotation", input,
                    OutlineRoutingTrace.Selection.from(input), null, version, .8, true,
                    null, false, false, understanding, old, null);
            var result = replay.replay(sample);
            assertEquals("ASK_CONFIRMATION", result.decision().action().name());
            assertEquals(version.equals("outline-policy-i06-2"), result.matchesRecorded());
            if (version.equals("outline-policy-i06-3")) assertTrue(result.decision().message().contains(message));
            assertFalse(result.executionReplayed());
        }
    }

    private OutlineRoutingReplaySample conditionalDiscussionSample(String version) {
        String message = "如果解释能说服我再采用。";
        var input = new OutlineRoutingInput("第二版", 2, List.of(1, 2), "user:0", message, List.of());
        var understanding = new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(new Intent(Type.ASK_ABOUT_OUTLINE, "outline:2", List.of(new Evidence("user:0", "解释"))),
                        new Intent(Type.ACCEPT_OUTLINE, "outline:2", List.of(new Evidence("user:0", "再采用")))),
                Relation.CONDITIONAL, null, null, .95);
        var old = new OutlineAdoptionDecision(OutlineAdoptionAction.ASK_CONFIRMATION,
                "条件满足后的修订稿仍需你审阅。是否先进行修订？不会自动采用未来版本。", "CONDITIONAL_REQUEST");
        return new OutlineRoutingReplaySample(OutlineRoutingReplaySample.VERSION, "conditional-discussion",
                input, OutlineRoutingTrace.Selection.from(input), null, version, .8, true,
                null, false, false, understanding, old, null);
    }

    private OutlineRoutingReplaySample multipleTargetPolicySample(String policyVersion) {
        String message = "第一版的开头和第二版的结局都要修改。";
        var input = new OutlineRoutingInput("第二版", 2, List.of(1, 2), "user:0", message, List.of());
        var understanding = new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(new Intent(Type.REQUEST_OUTLINE_REVISION, "outline:1", List.of(new Evidence("user:0", "第一版的开头"))),
                        new Intent(Type.REQUEST_OUTLINE_REVISION, "outline:2", List.of(new Evidence("user:0", "第二版的结局")))),
                Relation.UNRESOLVED, "修改第一版开头和第二版结局；处理方式待确认", Ambiguity.MULTIPLE_TARGETS, .95);
        var old = new OutlineAdoptionDecision(OutlineAdoptionAction.ASK_CONFIRMATION,
                "你提到了多个版本。希望只修改正在看的版本，还是先比较它们？", "MULTIPLE_TARGETS");
        return new OutlineRoutingReplaySample(OutlineRoutingReplaySample.VERSION, "multiple-targets",
                input, OutlineRoutingTrace.Selection.from(input), null, policyVersion, .8, true,
                null, false, false, understanding, old, null);
    }

    private OutlineRoutingReplaySample incompleteRevisionSample(String decoder) throws Exception {
        var input = new OutlineRoutingInput("第二版大纲", 2, List.of(1, 2), "user:0",
                "我要改结局，还想问为何哥哥失踪，先做哪件我没决定。", List.of());
        var recorder = new OutlineTraceRecorder("w", "c", "d27a", 0, 2, null, 0, 1, true);
        recorder.input(input, 0.8);
        recorder.metadata(new OutlineRoutingObservation.Metadata(decoder, null, null, null, null, null));
        try (var fixture = getClass().getResourceAsStream("/outline-routing-incomplete-revision-d27a.json")) {
            assertNotNull(fixture);
            recorder.rawOutput(new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        recorder.failure(new OutlineModelOutputException());
        return OutlineRoutingReplaySample.from(recorder.snapshot());
    }
    private OutlineRoutingReplaySample sample() {
        var recorder = new OutlineTraceRecorder("w", "c", "op", 0, 1, null, 0, 1, true);
        var input = new OutlineRoutingInput("大纲", 1, List.of(1), "user:0", "采用", List.of());
        recorder.input(input, 0.8);
        recorder.metadata(new OutlineRoutingObservation.Metadata("custom-interpreter", null, null, null, null, null));
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(new Intent(Type.ACCEPT_OUTLINE, "outline:1", List.of(new Evidence("user:0", "采用")))),
                Relation.SINGLE, null, null, 0.95);
        recorder.understood(result);
        recorder.decided(new OutlineRoutingPolicy(0.8).decide(input, result, true));
        recorder.success(new OutlineVersion("w", 1, "大纲", OutlineVersionStatus.ACCEPTED, 0));
        return OutlineRoutingReplaySample.from(recorder.snapshot());
    }
}
