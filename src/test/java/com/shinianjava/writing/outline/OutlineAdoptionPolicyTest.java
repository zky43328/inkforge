package com.shinianjava.writing.outline;

import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutlineAdoptionPolicyTest {

    private final OutlineAdoptionPolicy policy = new OutlineAdoptionPolicy(0.8);

    @Test
    void allowsAdoptionOnlyAfterAHighConfidenceStructuredResult() {
        OutlineAdoptionDecision decision = policy.decide(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "按这个大纲写", ""));

        assertEquals(OutlineAdoptionAction.ADOPT, decision.action());
    }

    @Test
    void turnsRevisionIntoAnotherPendingDraftAction() {
        OutlineAdoptionDecision decision = policy.decide(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.91, "第二幕改得更压抑", "第二幕改得更压抑"));

        assertEquals(OutlineAdoptionAction.REVISE, decision.action());
    }

    @Test
    void asksWhenIntentIsUnclearLowConfidenceOrEvidenceIsMissing() {
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION,
                policy.decide(new OutlineIntentClassification(
                        OutlineAdoptionIntent.UNCLEAR, 0.99, "这个大纲可以吗？", "")).action());
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION,
                policy.decide(new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.79, "按这个写", "")).action());
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION,
                policy.decide(new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.99, "", "")).action());
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION,
                policy.decide(null).action());
    }

    @Test
    void rejectsInvalidConfidenceInsteadOfCreatingADecision() {
        assertThrows(IllegalArgumentException.class,
                () -> new OutlineAdoptionPolicy(1.1));
        assertThrows(IllegalArgumentException.class,
                () -> new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, -0.1, "按这个写", ""));
    }

    @Test
    void asksWhenAdoptionIsExplicitButThereIsNoPendingOutline() {
        OutlineAdoptionDecision decision = policy.decide(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.ADOPT, 0.95, "按这个大纲写", ""),
                false);

        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, decision.action());
    }

    @Test
    void asksWhenAdoptionAndRevisionAppearTogether() {
        OutlineAdoptionDecision decision = policy.decide(
                new OutlineIntentClassification(
                        OutlineAdoptionIntent.REVISE, 0.95,
                        "可以采用，但第二幕还得改", "第二幕改得更紧张"),
                true,
                true);

        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, decision.action());
    }
}
