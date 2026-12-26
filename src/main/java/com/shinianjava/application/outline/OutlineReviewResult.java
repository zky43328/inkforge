package com.shinianjava.application.outline;

import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;
import com.shinianjava.writing.outline.OutlineVersion;

/**
 * 一次大纲审阅决策及其可能产生的版本结果。
 */
public record OutlineReviewResult(
        OutlineIntentClassification classification,
        OutlineAdoptionDecision decision,
        OutlineVersion changedVersion,
        OutlineUnderstanding understanding
) {
    public OutlineReviewResult(OutlineIntentClassification classification,
                               OutlineAdoptionDecision decision, OutlineVersion changedVersion) {
        this(classification, decision, changedVersion, null);
    }
}
