package com.shinianjava.application.outline.routing;

import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;

import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;

/**
 * 将分类结果转换为后端允许的动作。
 *
 * <p>这是安全边界：模型或规则分类器不能越过它直接改变正式大纲。</p>
 */
public final class OutlineAdoptionPolicy {

    private static final String CONFIRMATION_MESSAGE =
            "我还不能确定你的意思。是否采用当前大纲？请明确回复“采用”或告诉我需要修改的地方。";

    private final double minimumConfidence;

    public OutlineAdoptionPolicy(double minimumConfidence) {
        if (minimumConfidence < 0 || minimumConfidence > 1) {
            throw new IllegalArgumentException("最低置信度必须在 0 到 1 之间");
        }
        this.minimumConfidence = minimumConfidence;
    }

    public OutlineAdoptionDecision decide(OutlineIntentClassification classification) {
        return decide(classification, true);
    }

    /**
     * 根据分类结果和当前是否存在待审大纲决定允许的动作。
     */
    public OutlineAdoptionDecision decide(
            OutlineIntentClassification classification, boolean hasPendingOutline) {
        return decide(classification, hasPendingOutline, false);
    }

    /**
     * 根据分类结果、待审状态和复合意图冲突决定允许的动作。
     * 复合意图是安全拦截条件，优先级高于模型给出的 ADOPT／REVISE。
     */
    public OutlineAdoptionDecision decide(
            OutlineIntentClassification classification,
            boolean hasPendingOutline,
            boolean conflictingIntent) {
        if (conflictingIntent) {
            return askForConfirmation();
        }
        if (classification == null
                || classification.evidence().isBlank()
                || classification.confidence() < minimumConfidence) {
            return askForConfirmation();
        }

        return switch (classification.intent()) {
            case ADOPT -> hasPendingOutline
                    ? new OutlineAdoptionDecision(
                            OutlineAdoptionAction.ADOPT, "可以采用当前待审大纲")
                    : new OutlineAdoptionDecision(
                            OutlineAdoptionAction.ASK_CONFIRMATION,
                            "当前没有可采用的待审大纲，请先生成或修改大纲");
            case REVISE -> new OutlineAdoptionDecision(
                    OutlineAdoptionAction.REVISE, "保留正式大纲，继续生成待审修订");
            case UNCLEAR -> askForConfirmation();
        };
    }

    private OutlineAdoptionDecision askForConfirmation() {
        return new OutlineAdoptionDecision(
                OutlineAdoptionAction.ASK_CONFIRMATION,
                CONFIRMATION_MESSAGE);
    }
}
