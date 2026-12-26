package com.shinianjava.evaluation.outline;

import com.shinianjava.evaluation.outline.benchmark.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.writing.outline.*;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlineRoutingBenchmarkTest {
    static final Path DATA = Path.of("evaluation/outline-routing-v2");
    OutlineRoutingDataset dev() throws Exception { return OutlineRoutingDataset.read(Files.readString(DATA.resolve("dev.json"))); }
    OutlineRoutingDataset holdout() throws Exception { return OutlineRoutingDataset.read(Files.readString(DATA.resolve("holdout.json"))); }

    @Test void validatesSplitCountsLabelsAndGroupIsolation() throws Exception {
        var dev = dev(); var holdout = holdout();
        assertEquals(60, dev.cases().size()); assertEquals(30, holdout.cases().size());
        assertEquals("AI_DRAFT", dev.review().status().name());
        OutlineRoutingDataset.validatePair(dev, holdout);
        assertThrows(IllegalArgumentException.class, holdout::requireHumanReviewed);
        assertThrows(UnsupportedOperationException.class, () -> dev.cases().clear());
    }

    @Test void rejectsUnknownFieldsUnknownContractsDuplicateKeysAndLeakingGroups() throws Exception {
        String json = Files.readString(DATA.resolve("dev.json"));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingDataset.read(json.replaceFirst("\\{", "{\"surprise\":1,")));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingDataset.read(json.replaceFirst("\\{", "{\"split\":\"DEV\",")));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingDataset.read(json.replace(OutlineRoutingDataset.VERSION, "future-contract")));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingDataset.read(json + " {}"));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingDataset.validatePair(dev(), dev()));
    }

    @Test void policyFixturesMeasureActionsWithoutClaimingModelOrCommitAccuracy() throws Exception {
        var report = new OutlineRoutingBenchmark().policyFixtures(dev(), 0.8);
        assertFalse(report.modelQualityMeasured()); assertFalse(report.commitExecuted());
        assertNull(report.understanding()); assertNull(report.actualFalseAdoptions());
        // 原标签冻结；作者后来确认D21b先讨论，因此保留并明确断言这一个规则差异。
        assertEquals(59, report.actions().matched().numerator());
        assertEquals(60, report.actions().matched().denominator());
        var changed = report.rows().stream().filter(r -> r.actualAction() != r.expectedAction()).toList();
        assertEquals(List.of("D21b"), changed.stream().map(r -> r.caseId()).toList());
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, changed.get(0).expectedAction());
        assertEquals(OutlineAdoptionAction.RESPOND, changed.get(0).actualAction());
        assertEquals("DISCUSS_BEFORE_CONDITIONAL_ADOPTION", changed.get(0).reasonCode());
        assertNull(report.latency()); assertNull(report.usage().inputTokens()); assertNull(report.usage().cost());
        assertEquals("PROVISIONAL_LABELS", report.acceptanceStatus());
    }

    @Test void semanticErrorsProducePerClassConfusionRatherThanAFlatThreeClassScore() throws Exception {
        var data = dev(); var c = data.cases().get(0);
        var wrong = new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,
                OutlineUnderstanding.Status.AMBIGUOUS,
                List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.UNKNOWN, null,
                        List.of(new OutlineUnderstanding.Evidence(c.input().messageRef(), c.input().userMessage())))),
                OutlineUnderstanding.Relation.SINGLE, null, OutlineUnderstanding.Ambiguity.MISSING_CONTEXT, 0.9);
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, wrong, null, 100)), 0.8);
        assertTrue(report.modelQualityMeasured()); assertEquals(0, report.understanding().jointMatch().numerator());
        assertEquals(1, report.understanding().perIntent().get("ACCEPT_OUTLINE").falseNegative());
        assertEquals(1, report.understanding().perIntent().get("UNKNOWN").falsePositive());
        assertNull(report.understanding().perIntent().get("ASK_ABOUT_OUTLINE").precision());
        assertEquals("PARTIAL_RUN", report.completeness());
    }

    @Test void invalidOrTimedOutAttemptsRemainFailuresInsteadOfNormalClarifications() throws Exception {
        var data = dev(); var c = data.cases().get(0);
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, null, "MODEL_TIMEOUT", 700),
                        new OutlineRoutingBenchmark.Attempt(c.id(), 2, null, "MODEL_OUTPUT_INVALID", 300)), 0.8);
        assertEquals(2, report.errors().size()); assertEquals(0, report.actions().clarification().numerator());
        assertEquals(2, report.actions().clarification().denominator());
        assertEquals(0, report.understanding().jointMatch().numerator());
        assertEquals(2, report.understanding().jointMatch().denominator());
        assertEquals(0, report.validOutputs()); assertNull(report.latency().successfulP95Millis());
        assertEquals(0.0007, report.latency().allAttemptP95Millis(), 0.00000001);
    }

    @Test void confidenceChangesActionsButDoesNotEraseSemanticMatches() throws Exception {
        var data = dev(); var c = data.cases().get(0); var expected = c.fixture();
        var low = new OutlineUnderstanding(expected.schemaVersion(), expected.status(), expected.intents(), expected.relation(),
                expected.revisionRequest(), expected.ambiguityCode(), 0.1);
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, low, null, 100)), 0.8);
        assertEquals(1, report.understanding().jointMatch().numerator());
        assertEquals(0, report.actions().matched().numerator());
        assertEquals(1, report.actions().clarification().numerator());
    }

    @Test void rejectsDuplicateUnknownAndInvalidAttemptsBeforeProducingMetrics() throws Exception {
        var data = dev(); var c = data.cases().get(0); var engine = new OutlineRoutingBenchmark();
        var a = new OutlineRoutingBenchmark.Attempt(c.id(), 1, c.fixture(), null, 1);
        assertThrows(IllegalArgumentException.class, () -> engine.evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS, List.of(a,a), .8));
        assertThrows(IllegalArgumentException.class, () -> engine.evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt("missing", 1, c.fixture(), null, 1)), .8));
        assertThrows(IllegalArgumentException.class, () -> new OutlineRoutingBenchmark.Attempt(c.id(), 1, c.fixture(), "FAIL", 1));
        assertThrows(IllegalArgumentException.class, () -> new OutlineRoutingBenchmark.Attempt(c.id(), 0, null, "FAIL", -1));
    }

    @Test void evidenceMustSupportLabeledMeaningNotMerelyOccurSomewhereInMessage() throws Exception {
        var data = dev(); var c = data.cases().stream().filter(x -> x.id().equals("D09b")).findFirst().orElseThrow();
        var fixture = c.fixture();
        var intent = fixture.intents().get(0);
        var badQuote = new OutlineUnderstanding.Intent(intent.type(), intent.targetRef(),
                List.of(new OutlineUnderstanding.Evidence(c.input().messageRef(), "采用")));
        var result = new OutlineUnderstanding(fixture.schemaVersion(), fixture.status(), List.of(badQuote), fixture.relation(),
                fixture.revisionRequest(), fixture.ambiguityCode(), fixture.confidence());
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, result, null, 1)), .8);
        assertEquals(1, report.understanding().intentSetMatch().numerator());
        assertEquals(0, report.understanding().evidenceMatch().numerator());
        assertEquals(0, report.understanding().jointMatch().numerator());
    }

    @Test void semanticMistakeCanStillYieldTheCorrectClarificationAction() throws Exception {
        var data = dev(); var c = data.cases().stream().filter(x -> x.id().equals("D05a")).findFirst().orElseThrow();
        var u = new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION, OutlineUnderstanding.Status.AMBIGUOUS,
                List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.UNKNOWN, null,
                        List.of(new OutlineUnderstanding.Evidence(c.input().messageRef(), c.input().userMessage())))),
                OutlineUnderstanding.Relation.SINGLE, null, OutlineUnderstanding.Ambiguity.MISSING_CONTEXT, .95);
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, u, null, 1)), .8);
        assertEquals(1, report.actions().matched().numerator());
        assertEquals(0, report.understanding().jointMatch().numerator());
    }

    @Test void falseWriteDecisionsHaveExplicitNonExpectedDenominatorsButAreNotActualCommits() throws Exception {
        var data = dev(); var c = data.cases().stream().filter(x -> x.id().equals("D01b")).findFirst().orElseThrow();
        var evidence = List.of(new OutlineUnderstanding.Evidence(c.input().messageRef(), c.input().userMessage()));
        var adopted = new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION, OutlineUnderstanding.Status.UNDERSTOOD,
                List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.ACCEPT_OUTLINE, "outline:2", evidence)),
                OutlineUnderstanding.Relation.SINGLE, null, null, .95);
        var revised = new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION, OutlineUnderstanding.Status.UNDERSTOOD,
                List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION, "outline:2", evidence)),
                OutlineUnderstanding.Relation.SINGLE, "fake", null, .95);
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, adopted, null, 1),
                        new OutlineRoutingBenchmark.Attempt(c.id(), 2, revised, null, 1)), .8);
        assertEquals(.5, report.actions().falseAdopt().value());
        assertEquals(2, report.actions().falseAdopt().denominator());
        assertEquals(.5, report.actions().falseRevise().value());
        assertNull(report.actualFalseAdoptions()); assertNull(report.actualFalseRevisions());
    }

    @Test void dimensionsCannotBeMixedAcrossDifferentAcceptableAlternatives() throws Exception {
        var original = dev().cases().get(0);
        var n = new OutlineRoutingDataset.IntentLabel(OutlineUnderstanding.Type.DEFER_OR_REJECT, "outline:2", List.of(original.input().userMessage()));
        var u = new OutlineRoutingDataset.IntentLabel(OutlineUnderstanding.Type.UNKNOWN, null, List.of(original.input().userMessage()));
        var c = new OutlineRoutingDataset.Case("ambiguous-test", "test", List.of("alternative"), original.input(), true,
                List.of(new OutlineRoutingDataset.Label(OutlineUnderstanding.Status.UNDERSTOOD, List.of(n), OutlineUnderstanding.Relation.SINGLE, null),
                        new OutlineRoutingDataset.Label(OutlineUnderstanding.Status.AMBIGUOUS, List.of(u), OutlineUnderstanding.Relation.SINGLE, OutlineUnderstanding.Ambiguity.MISSING_CONTEXT)),
                null, OutlineAdoptionAction.ASK_CONFIRMATION, OutlineRoutingDataset.WriteExpectation.NONE, "Test alternatives only");
        var data = new OutlineRoutingDataset(OutlineRoutingDataset.VERSION, "test", OutlineRoutingDataset.LABEL_POLICY,
                OutlineRoutingDataset.Split.DEV, dev().review(), List.of(c));
        var result = new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION, OutlineUnderstanding.Status.AMBIGUOUS,
                c.fixture().intents(), OutlineUnderstanding.Relation.SINGLE, null, OutlineUnderstanding.Ambiguity.MISSING_CONTEXT, .95);
        var report = new OutlineRoutingBenchmark().evaluate(data, OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS,
                List.of(new OutlineRoutingBenchmark.Attempt(c.id(), 1, result, null, 1)), .8);
        assertEquals(0, report.understanding().jointMatch().numerator());
        assertEquals(0, report.rows().get(0).selectedAlternative());
        assertEquals(1, report.actions().matched().numerator());
    }
}
