package com.shinianjava.runtime.routing;

import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation.Metadata;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** 不可变执行快照；全文仅留内存或由调用方显式导出，不写入常规日志。 */
public record OutlineRoutingTrace(
        String traceId, String workId, String conversationId, String operationId,
        int sourceMessageIndex, int targetOutlineVersion, String clarificationId,
        Instant startedAt, Status status, long elapsedNanos, Basis basis, Selection selection,
        OutlineRoutingInput input, Metadata metadata, String policyVersion, Double minimumConfidence,
        OutlineUnderstanding understanding, OutlineAdoptionDecision decision, Execution execution,
        String rawOutput, boolean rawOutputCaptured, boolean rawOutputTruncated,
        int modelCalls, Usage usage, List<Phase> phases) {
    public enum Status { RUNNING, SUCCEEDED, FAILED }
    public record Basis(long requirementVersion, int messageCount, boolean hasPendingOutline) {}
    public record Selection(String stage, String catalogVersion, String contextSelectorVersion, List<String> candidates) {
        public static final String CATALOG_VERSION = "outline-review-catalog-v2-1";
        public static final String CONTEXT_VERSION = "previous-six-i03-1";
        public Selection { candidates = List.copyOf(candidates); }
        public static Selection from(OutlineRoutingInput input) {
            return new Selection(input.stage(), CATALOG_VERSION, CONTEXT_VERSION,
                    input.candidates().stream().map(Enum::name).toList());
        }
    }
    public record Execution(String outcome, Integer changedVersion, String errorCode, boolean timeout, boolean interrupted) {}
    public record Phase(String phase, long elapsedNanos, boolean succeeded) {}
    public record Usage(Long inputTokens, Long outputTokens, Long cacheTokens, BigDecimal cost) {}
    public OutlineRoutingTrace { phases = List.copyOf(phases); }
}
