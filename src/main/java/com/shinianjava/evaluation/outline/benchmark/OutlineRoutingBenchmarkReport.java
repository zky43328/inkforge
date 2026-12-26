package com.shinianjava.evaluation.outline.benchmark;

import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.writing.outline.OutlineAdoptionAction;
import java.math.BigDecimal;
import java.util.*;

public record OutlineRoutingBenchmarkReport(
        String reportVersion, String datasetVersion, String labelPolicyVersion, String split, String labelStatus,
        String source, boolean modelQualityMeasured, boolean commitExecuted, String acceptanceStatus,
        String completeness, int datasetCases, int evaluatedCases, int attempts, int validOutputs,
        UnderstandingMetrics understanding, ActionMetrics actions, Map<String, Integer> errors,
        Latency latency, Usage usage, Long actualFalseAdoptions, Long actualFalseRevisions, List<Row> rows) {
    public record Ratio(long numerator, long denominator, Double value) {
        public static Ratio of(long n, long d) { return new Ratio(n, d, d == 0 ? null : (double)n / d); }
    }
    /** 每类的二元混淆矩阵，支持一条消息同时有多个意图；不是强行五选一。 */
    public record ClassMetrics(long truePositive, long falsePositive, long falseNegative, long trueNegative,
                               Double precision, Double recall, Double f1) {}
    public record UnderstandingMetrics(Ratio intentSetMatch, Ratio statusMatch, Ratio relationMatch,
                                        Ratio targetMatch, Ratio evidenceMatch, Ratio jointMatch,
                                        Map<String, ClassMetrics> perIntent,
                                        Map<String, Map<String, Integer>> statusConfusion,
                                        Map<String, Map<String, Integer>> relationConfusion) {}
    public record ActionMetrics(Ratio matched, Ratio falseAdopt, Ratio falseRevise,
                                 Ratio clarification, Ratio automaticActionCoverage,
                                 Map<String, Map<String, Integer>> confusion) {}
    /** 样本经验分位数，nearest-rank；不是生产 HTTP P95 或吞吐。 */
    public record Latency(int allAttemptCount, Double allAttemptP50Millis, Double allAttemptP95Millis,
                          int successfulCount, Double successfulP95Millis) {}
    public record Usage(Long inputTokens, Long outputTokens, Long cacheTokens, BigDecimal cost) {}
    public record Row(String caseId, int repetition, String errorCode, Integer selectedAlternative,
                      Boolean intentSetMatch, Boolean statusMatch, Boolean relationMatch, Boolean targetMatch,
                      Boolean evidenceMatch, Boolean jointMatch, OutlineUnderstanding understanding,
                      OutlineAdoptionAction expectedAction, OutlineAdoptionAction actualAction,
                      String reasonCode, Long elapsedNanos) {}
}
