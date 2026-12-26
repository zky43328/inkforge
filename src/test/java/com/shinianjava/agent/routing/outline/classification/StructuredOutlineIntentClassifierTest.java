package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;

import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 用假模型验证分类器可替换，且模型结果必须经过策略门才能变成允许动作。
 */
class StructuredOutlineIntentClassifierTest {

    private final OutlineAdoptionPolicy policy = new OutlineAdoptionPolicy(0.8);

    @Test
    void fakeModelAdoptionResultBecomesAdoptionAction() {
        FakeModelClassifier classifier = new FakeModelClassifier(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.94, "就按这个大纲写", ""));

        OutlineIntentClassification classification = classifier.classify(
                "当前大纲", "就按这个大纲写");
        OutlineAdoptionDecision decision = policy.decide(classification);

        assertEquals(OutlineAdoptionAction.ADOPT, decision.action());
        assertEquals("当前大纲", classifier.receivedOutline);
        assertEquals("就按这个大纲写", classifier.receivedMessage);
    }

    @Test
    void fakeModelRevisionResultDoesNotAdoptFormalOutline() {
        FakeModelClassifier classifier = new FakeModelClassifier(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.91, "第二幕节奏太快", "第二幕改得更压抑"));

        OutlineAdoptionDecision decision = policy.decide(
                classifier.classify("当前大纲", "第二幕节奏太快，改得更压抑一些"));

        assertEquals(OutlineAdoptionAction.REVISE, decision.action());
    }

    @Test
    void fakeModelUnclearResultMustAskInsteadOfChangingState() {
        FakeModelClassifier classifier = new FakeModelClassifier(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.UNCLEAR, 0.97, "这个大纲可以吗？", ""));

        OutlineAdoptionDecision decision = policy.decide(
                classifier.classify("当前大纲", "这个大纲可以吗？"));

        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, decision.action());
    }

    private static final class FakeModelClassifier implements OutlineIntentClassifier {
        private final OutlineIntentClassification result;
        private String receivedOutline;
        private String receivedMessage;

        private FakeModelClassifier(OutlineIntentClassification result) {
            this.result = result;
        }

        @Override
        public OutlineIntentClassification classify(String currentOutline, String userMessage) {
            receivedOutline = currentOutline;
            receivedMessage = userMessage;
            return result;
        }
    }
}
