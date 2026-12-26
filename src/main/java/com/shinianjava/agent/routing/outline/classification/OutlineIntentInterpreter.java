package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;

/** V2 理解契约，不持有采用或保存服务。旧 OutlineIntentClassifier 保留供 V1 兼容。 */
@FunctionalInterface
public interface OutlineIntentInterpreter {
    OutlineUnderstanding interpret(OutlineRoutingInput input);

    default OutlineUnderstanding interpret(OutlineRoutingInput input, OutlineRoutingObservation observation) {
        observation.metadata(new OutlineRoutingObservation.Metadata("custom-interpreter", null, null, null, null, null));
        // 自定义实现未报告 HTTP／解析细节，不能虚构分阶段模型指标。
        return observation.measure("INTERPRET", () -> interpret(input));
    }
}
