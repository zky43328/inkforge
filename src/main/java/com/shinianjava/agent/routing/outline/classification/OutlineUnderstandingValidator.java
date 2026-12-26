package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;

/** 检查证据来自当前作者消息，目标属于冻结输入；原文命中仍不能证明语义正确。 */
public final class OutlineUnderstandingValidator {
    public void validate(OutlineRoutingInput input, OutlineUnderstanding result) {
        if (result == null) throw new OutlineModelOutputException();
        for (var intent : result.intents()) {
            if (!input.candidates().contains(intent.type())
                    || (intent.targetRef() != null && !input.allowedTargetRefs().contains(intent.targetRef()))) {
                throw new OutlineModelOutputException();
            }
            for (var evidence : intent.evidence()) {
                if (!input.messageRef().equals(evidence.messageRef())
                        || !input.userMessage().contains(evidence.quote())) {
                    throw new OutlineModelOutputException();
                }
            }
        }
    }
}
