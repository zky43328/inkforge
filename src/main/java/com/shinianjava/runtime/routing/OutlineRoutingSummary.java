package com.shinianjava.runtime.routing;

import java.time.Instant;
import java.util.*;
import com.shinianjava.writing.outline.OutlineAdoptionAction;

/** 当前进程保留的指定范围操作，不等于所有 HTTP 请求或历史全量。 */
public record OutlineRoutingSummary(
        Instant windowStartedAt, Instant observedAt, int operations, int inProgress, int completed,
        int succeeded, int failed, int technicalFailures, int conflicts, int semanticDecisions,
        int clarifications, Double clarificationRate, Double failedOperationRate, Double technicalFailureRate,
        int observedModelCalls, int timeouts, Long p50Nanos, Long p95Nanos, Map<String, Integer> failureCodes) {
    public OutlineRoutingSummary { failureCodes = Map.copyOf(failureCodes); }
    public static OutlineRoutingSummary summarize(List<OutlineRoutingTrace> traces) {
        Map<String, OutlineRoutingTrace> unique = new LinkedHashMap<>();
        traces.forEach(t -> unique.put(t.traceId(), t));
        int running = 0, success = 0, failed = 0, decisions = 0, clarify = 0, models = 0, timeouts = 0, technical = 0, conflicts = 0;
        List<Long> latency = new ArrayList<>();
        Map<String, Integer> codes = new HashMap<>();
        Instant start = null;
        for (var trace : unique.values()) {
            if (start == null || trace.startedAt().isBefore(start)) start = trace.startedAt();
            models += trace.modelCalls();
            if (trace.status() == OutlineRoutingTrace.Status.RUNNING) { running++; continue; }
            latency.add(trace.elapsedNanos());
            if (trace.status() == OutlineRoutingTrace.Status.SUCCEEDED) success++;
            else {
                failed++;
                String code = trace.execution().errorCode();
                codes.merge(code, 1, Integer::sum);
                if (code.equals("CONFLICT")) conflicts++;
                else if (!code.equals("INVALID_REQUEST")) technical++;
                if (trace.execution().timeout()) timeouts++;
            }
            if (trace.decision() != null) {
                decisions++;
                if (trace.decision().action() == OutlineAdoptionAction.ASK_CONFIRMATION) clarify++;
            }
        }
        latency.sort(Long::compareTo);
        int complete = success + failed;
        return new OutlineRoutingSummary(start, Instant.now(), unique.size(), running, complete, success, failed,
                technical, conflicts, decisions, clarify, rate(clarify, decisions), rate(failed, complete), rate(technical, complete),
                models, timeouts, percentile(latency, 0.50), percentile(latency, 0.95), codes);
    }
    private static Double rate(int count, int total) { return total == 0 ? null : (double) count / total; }
    private static Long percentile(List<Long> values, double fraction) {
        return values.isEmpty() ? null : values.get((int) Math.ceil(values.size() * fraction) - 1);
    }
}
