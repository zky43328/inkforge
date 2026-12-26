package com.shinianjava.evaluation.outline;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;

/**
 * 一条固定的大纲意图评测样本。
 */
public record OutlineIntentEvaluationCase(
        String id,
        String currentOutline,
        String userMessage,
        OutlineAdoptionIntent expectedIntent
) {
    public OutlineIntentEvaluationCase {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("评测案例 ID 不能为空");
        if (currentOutline == null || currentOutline.isBlank()) {
            throw new IllegalArgumentException("评测案例的大纲不能为空");
        }
        if (userMessage == null || userMessage.isBlank()) {
            throw new IllegalArgumentException("评测案例的作者消息不能为空");
        }
        if (expectedIntent == null) throw new IllegalArgumentException("期望意图不能为空");
    }
}
