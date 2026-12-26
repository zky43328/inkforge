package com.shinianjava.evaluation.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation.Metadata;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.runtime.routing.OutlineRoutingTrace;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;

/** 手动导出的明确样本；不包含执行授权或稿件存储引用。样本是资料，不是可信操作请求。 */
public record OutlineRoutingReplaySample(
        String sampleVersion, String traceId, OutlineRoutingInput input, OutlineRoutingTrace.Selection selection, Metadata metadata,
        String policyVersion, Double minimumConfidence, boolean hasPendingOutline,
        String rawOutput, boolean rawOutputCaptured, boolean rawOutputTruncated,
        OutlineUnderstanding recordedUnderstanding, OutlineAdoptionDecision recordedDecision,
        String recordedFailureCode) {
    public static final String VERSION = "outline-routing-replay-v1";
    public static OutlineRoutingReplaySample from(OutlineRoutingTrace trace) {
        return new OutlineRoutingReplaySample(VERSION, trace.traceId(), trace.input(), trace.selection(), trace.metadata(),
                trace.policyVersion(), trace.minimumConfidence(), trace.basis().hasPendingOutline(),
                trace.rawOutput(), trace.rawOutputCaptured(), trace.rawOutputTruncated(),
                trace.understanding(), trace.decision(), trace.execution() == null ? null : trace.execution().errorCode());
    }
}
