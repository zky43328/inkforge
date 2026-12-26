package com.shinianjava.application.discussion;

import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation;

/** 只生成解释文本；不追加会话、不采用或修改稿件。 */
public interface OutlineDiscussionGenerator {
    String generate(OutlineDiscussionInput input, OutlineRoutingObservation observation);
}
