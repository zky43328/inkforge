package com.shinianjava.agent.routing.outline.model;

import java.util.Objects;

/**
 * 分类器返回的结构化意图结果。
 */
public record OutlineIntentClassification(
        OutlineAdoptionIntent intent,
        double confidence,
        String evidence,
        String revisionRequest
) {
    public OutlineIntentClassification {
        Objects.requireNonNull(intent, "意图不能为空");
        if (Double.isNaN(confidence) || confidence < 0 || confidence > 1) {
            throw new IllegalArgumentException("置信度必须在 0 到 1 之间");
        }
        evidence = evidence == null ? "" : evidence;
        revisionRequest = revisionRequest == null ? "" : revisionRequest;
    }
}
