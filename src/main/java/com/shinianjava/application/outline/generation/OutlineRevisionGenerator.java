package com.shinianjava.application.outline.generation;

import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation;

/** 只生成完整待审内容，无会话、版本或文件写入权限。 */
public interface OutlineRevisionGenerator {
    String generate(OutlineRevisionInput input, OutlineRoutingObservation observation);
}
