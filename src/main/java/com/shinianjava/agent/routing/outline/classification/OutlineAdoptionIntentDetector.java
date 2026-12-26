package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;

import java.util.List;
import java.util.Locale;

/**
 * 将作者的自然语句分类为采用、修改或不明确。
 *
 * <p>这个类只做意图判断，不保存大纲，也不直接改变正式状态。这样即使
 * 判断结果为 ADOPT，后续仍然必须经过大纲业务服务的版本和状态检查。</p>
 */
public final class OutlineAdoptionIntentDetector implements OutlineIntentClassifier {

    private static final List<String> REVISION_SIGNALS = List.of(
            "修改", "改成", "改得", "改一下", "改为", "调整", "补充", "删掉", "删除", "换成",
            "重写", "不满意", "不符合", "再改"
    );

    private static final List<String> REVISION_NEGATIONS = List.of(
            "不用修改", "无需修改", "不需要修改", "不用再改", "不再修改"
    );

    private static final List<String> ADOPTION_SIGNALS = List.of(
            "确认采用", "正式采用", "采用这个大纲", "采用当前大纲",
            "按这个大纲写", "按这个写", "就这样写", "可以开始写",
            "开始创作", "进入创作", "满意了"
    );

    public OutlineAdoptionIntent detect(String message) {
        if (message == null || message.isBlank()) {
            return OutlineAdoptionIntent.UNCLEAR;
        }

        String text = message.trim().toLowerCase(Locale.ROOT);
        if (isQuestion(text)) {
            return OutlineAdoptionIntent.UNCLEAR;
        }

        boolean asksForRevision = containsAny(text, REVISION_SIGNALS)
                && !containsAny(text, REVISION_NEGATIONS);
        if (asksForRevision) {
            return OutlineAdoptionIntent.REVISE;
        }

        if (containsAny(text, ADOPTION_SIGNALS)) {
            return OutlineAdoptionIntent.ADOPT;
        }

        return OutlineAdoptionIntent.UNCLEAR;
    }

    @Override
    public OutlineIntentClassification classify(String currentOutline, String userMessage) {
        OutlineAdoptionIntent intent = detect(userMessage);
        String evidence = userMessage == null ? "" : userMessage.trim();
        String revisionRequest = intent == OutlineAdoptionIntent.REVISE ? evidence : "";
        // 规则基线没有模型置信度，使用保守值，不能绕过较高的策略门阈值。
        return new OutlineIntentClassification(intent, 0.5, evidence, revisionRequest);
    }

    private boolean containsAny(String text, List<String> signals) {
        return signals.stream().anyMatch(text::contains);
    }

    private boolean isQuestion(String text) {
        return text.contains("?")
                || text.contains("？")
                || text.contains("吗")
                || text.contains("怎样")
                || text.contains("怎么")
                || text.contains("如何")
                || text.contains("是否");
    }
}
