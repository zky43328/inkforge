package com.shinianjava.evaluation.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentConflictGuard;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;

import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;

import java.util.List;

/**
 * 在固定语料上运行分类器并计算指标，不负责保存业务状态。
 */
public final class OutlineIntentEvaluator {

    private final OutlineAdoptionPolicy policy;
    private final OutlineIntentConflictGuard conflictGuard;

    public OutlineIntentEvaluator(OutlineAdoptionPolicy policy) {
        this.policy = policy;
        this.conflictGuard = new OutlineIntentConflictGuard();
    }

    public OutlineIntentEvaluationReport evaluate(
            List<OutlineIntentEvaluationCase> cases,
            OutlineIntentClassifier classifier) {
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("评测语料不能为空");
        }
        if (classifier == null) {
            throw new IllegalArgumentException("分类器不能为空");
        }

        int correct = 0;
        int adoptionFalsePositive = 0;
        int nonAdoptionExpected = 0;
        int revisionMatched = 0;
        int revisionExpected = 0;
        int askConfirmation = 0;
        long started = System.nanoTime();

        for (OutlineIntentEvaluationCase item : cases) {
            OutlineIntentClassification classification = classifier.classify(
                    item.currentOutline(), item.userMessage());
            if (classification == null) {
                throw new IllegalStateException("分类器返回了 null：" + item.id());
            }

            if (classification.intent() == item.expectedIntent()) correct++;
            if (item.expectedIntent() != com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent.ADOPT) {
                nonAdoptionExpected++;
                if (classification.intent()
                        == com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent.ADOPT) {
                    adoptionFalsePositive++;
                }
            }
            if (item.expectedIntent()
                    == com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent.REVISE) {
                revisionExpected++;
                if (classification.intent()
                        == com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent.REVISE) {
                    revisionMatched++;
                }
            }

            if (policy.decide(
                    classification,
                    true,
                    conflictGuard.hasConflict(item.userMessage())).action()
                    == OutlineAdoptionAction.ASK_CONFIRMATION) {
                askConfirmation++;
            }
        }

        long elapsedNanos = System.nanoTime() - started;
        long elapsedMillis = elapsedNanos / 1_000_000;
        return new OutlineIntentEvaluationReport(
                cases.size(),
                correct,
                ratio(correct, cases.size()),
                adoptionFalsePositive,
                nonAdoptionExpected,
                ratio(adoptionFalsePositive, nonAdoptionExpected),
                revisionMatched,
                revisionExpected,
                ratio(revisionMatched, revisionExpected),
                askConfirmation,
                ratio(askConfirmation, cases.size()),
                elapsedMillis,
                elapsedNanos / 1_000_000.0 / cases.size());
    }

    private double ratio(int numerator, int denominator) {
        return denominator == 0 ? 0.0 : (double) numerator / denominator;
    }
}
