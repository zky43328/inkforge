package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OutlineAdoptionIntentDetectorTest {

    private final OutlineAdoptionIntentDetector detector =
            new OutlineAdoptionIntentDetector();

    @Test
    void detectsExplicitAdoptionInNaturalLanguage() {
        assertEquals(OutlineAdoptionIntent.ADOPT,
                detector.detect("这个大纲可以，就按这个大纲写"));
        assertEquals(OutlineAdoptionIntent.ADOPT,
                detector.detect("我确认采用当前大纲，开始创作吧"));
        assertEquals(OutlineAdoptionIntent.ADOPT,
                detector.detect("这个版本我满意了"));
    }

    @Test
    void detectsRevisionBeforeAdoptionWhenMessageContainsBoth() {
        assertEquals(OutlineAdoptionIntent.REVISE,
                detector.detect("整体可以，但第二幕节奏太快，改得更压抑一些"));
        assertEquals(OutlineAdoptionIntent.REVISE,
                detector.detect("先修改人物动机，修改后再采用"));
    }

    @Test
    void recognizesExplicitNegationOfRevision() {
        assertEquals(OutlineAdoptionIntent.ADOPT,
                detector.detect("不用修改，就按这个写"));
    }

    @Test
    void asksForClarificationWhenStatementIsNotSafeToExecute() {
        assertEquals(OutlineAdoptionIntent.UNCLEAR,
                detector.detect("这个大纲可以吗？"));
        assertEquals(OutlineAdoptionIntent.UNCLEAR,
                detector.detect("主角职业换成邮递员后会怎样？"));
        assertEquals(OutlineAdoptionIntent.UNCLEAR,
                detector.detect("嗯，我看看"));
        assertEquals(OutlineAdoptionIntent.UNCLEAR,
                detector.detect("   "));
        assertEquals(OutlineAdoptionIntent.UNCLEAR,
                detector.detect(null));
    }

    @Test
    void exposesTheSameRuleThroughTheReplaceableClassifierContract() {
        OutlineIntentClassification result = detector.classify(
                "当前大纲", "就按这个大纲写");

        assertEquals(OutlineAdoptionIntent.ADOPT, result.intent());
        assertEquals("就按这个大纲写", result.evidence());
    }
}
