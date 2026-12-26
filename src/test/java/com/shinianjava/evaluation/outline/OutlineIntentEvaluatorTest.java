package com.shinianjava.evaluation.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutlineIntentEvaluatorTest {

    private final List<OutlineIntentEvaluationCase> cases = List.of(
            new OutlineIntentEvaluationCase(
                    "adopt", "当前大纲", "按这个写", OutlineAdoptionIntent.ADOPT),
            new OutlineIntentEvaluationCase(
                    "revise", "当前大纲", "第二幕改压抑", OutlineAdoptionIntent.REVISE),
            new OutlineIntentEvaluationCase(
                    "unclear", "当前大纲", "这个大纲可以吗？", OutlineAdoptionIntent.UNCLEAR));

    @Test
    void reportsAccuracySafetyRecallAndClarificationRate() {
        Map<String, OutlineIntentEvaluationCase> byMessage = cases.stream()
                .collect(Collectors.toMap(OutlineIntentEvaluationCase::userMessage, Function.identity()));
        OutlineIntentClassifier classifier = (outline, message) -> {
            OutlineIntentEvaluationCase item = byMessage.get(message);
            return new OutlineIntentClassification(item.expectedIntent(), 0.95, message, "");
        };

        OutlineIntentEvaluationReport report = new OutlineIntentEvaluator(
                new OutlineAdoptionPolicy(0.8)).evaluate(cases, classifier);

        assertEquals(3, report.totalCases());
        assertEquals(3, report.correctIntentCount());
        assertEquals(1.0, report.intentAccuracy());
        assertEquals(0, report.adoptionFalsePositiveCount());
        assertEquals(2, report.nonAdoptionExpectedCount());
        assertEquals(0.0, report.adoptionFalsePositiveRate());
        assertEquals(1, report.revisionMatchedCount());
        assertEquals(1, report.revisionExpectedCount());
        assertEquals(1.0, report.revisionRecall());
        assertEquals(1, report.askConfirmationCount(), "UNCLEAR 应进入追问");
        assertEquals(1.0 / 3.0, report.clarificationRate());
    }

    @Test
    void exposesAdoptionFalsePositiveWhenClassifierIsUnsafe() {
        OutlineIntentClassifier unsafe = (outline, message) ->
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.99, message, "");

        OutlineIntentEvaluationReport report = new OutlineIntentEvaluator(
                new OutlineAdoptionPolicy(0.8)).evaluate(cases, unsafe);

        assertEquals(2, report.adoptionFalsePositiveCount());
        assertEquals(2, report.nonAdoptionExpectedCount());
        assertEquals(1.0, report.adoptionFalsePositiveRate());
        assertEquals(0, report.askConfirmationCount());
    }

    @Test
    void rejectsEmptyCorpusAndNullClassifier() {
        OutlineIntentEvaluator evaluator = new OutlineIntentEvaluator(
                new OutlineAdoptionPolicy(0.8));

        assertThrows(IllegalArgumentException.class,
                () -> evaluator.evaluate(List.of(), (outline, message) -> null));
        assertThrows(IllegalArgumentException.class,
                () -> evaluator.evaluate(cases, null));
    }
}
