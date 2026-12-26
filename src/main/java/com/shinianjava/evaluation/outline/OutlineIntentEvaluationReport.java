package com.shinianjava.evaluation.outline;

/**
 * 一轮意图分类评测的可量化结果。
 */
public record OutlineIntentEvaluationReport(
        int totalCases,
        int correctIntentCount,
        double intentAccuracy,
        int adoptionFalsePositiveCount,
        int nonAdoptionExpectedCount,
        double adoptionFalsePositiveRate,
        int revisionMatchedCount,
        int revisionExpectedCount,
        double revisionRecall,
        int askConfirmationCount,
        double clarificationRate,
        long totalElapsedMillis,
        double averageLatencyMillis
) {
}
