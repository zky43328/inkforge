package com.shinianjava.writing.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlineRoutingPolicyTest {
    private final OutlineRoutingPolicy policy = new OutlineRoutingPolicy(0.8);

    @ParameterizedTest
    @CsvSource({
            "不用修改，直接采用第3版,ACCEPT_OUTLINE,ADOPT",
            "不要采用，先改结尾,REQUEST_OUTLINE_REVISION,REVISE",
            "角色说‘确认采用计划’，这句太生硬,REQUEST_OUTLINE_REVISION,REVISE",
            "这样写会不会更好,ASK_ABOUT_OUTLINE,RESPOND",
            "先不采用，也不用修改,DEFER_OR_REJECT,NO_CHANGE"
    })
    void singleSemanticIntentDeterminesActionWithoutKeywordConflictRules(
            String message, Type type, OutlineAdoptionAction action) {
        OutlineUnderstanding result = understood(message, type, Relation.SINGLE);
        assertEquals(action, policy.decide(input(message), result, true).action());
    }

    @Test
    void sequentialRevisionFirstAsksAsConfirmedByAuthor() {
        String message = "先修改第二幕，再给我看";
        var decision = policy.decide(input(message),
                understood(message, Type.REQUEST_OUTLINE_REVISION, Relation.SEQUENTIAL), true);
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, decision.action());
        assertEquals("SEQUENTIAL_REQUEST", decision.reasonCode());
    }

    @Test
    void adoptionTogetherWithRevisionFirstAsks() {
        String message = "可以采用，但第二幕还得改";
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(message, Type.ACCEPT_OUTLINE, "outline:3"),
                        intent(message, Type.REQUEST_OUTLINE_REVISION, "outline:3")),
                Relation.UNRESOLVED, "修改第二幕", Ambiguity.CONFLICTING_INTENTS, 0.99);
        var decision = policy.decide(input(message), result, true);
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, decision.action());
        assertEquals("CONFLICTING_INTENTS", decision.reasonCode());
    }

    @Test
    void conditionalAdoptionDoesNotGrantPermissionForFutureVersion() {
        String message = "如果结尾改好了就采用";
        var decision = policy.decide(input(message),
                understood(message, Type.ACCEPT_OUTLINE, Relation.CONDITIONAL), true);
        assertEquals(OutlineAdoptionAction.ASK_CONFIRMATION, decision.action());
        assertEquals("CONDITIONAL_REQUEST", decision.reasonCode());
    }

    @Test
    void existingButDifferentTargetDoesNotAuthorizeSelectedVersion() {
        String message = "采用第2版";
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(intent(message, Type.ACCEPT_OUTLINE, "outline:2")),
                Relation.SINGLE, null, null, 0.99);
        assertEquals("TARGET_MISMATCH", policy.decide(input(message), result, true).reasonCode());
    }

    @Test
    void multipleTargetsAreNotCollapsedIntoLatestVersion() {
        String message = "第2版不错，第3版开头再改改";
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(message, Type.ASK_ABOUT_OUTLINE, "outline:2"),
                        intent(message, Type.REQUEST_OUTLINE_REVISION, "outline:3")),
                Relation.UNRESOLVED, "修改第3版开头", Ambiguity.MULTIPLE_TARGETS, 0.99);
        assertEquals("MULTIPLE_TARGETS", policy.decide(input(message), result, true).reasonCode());
    }

    @Test
    void ambiguousShortAnswerAsksWhatItRefersTo() {
        String message = "好";
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(intent(message, Type.UNKNOWN, null)), Relation.SINGLE,
                null, Ambiguity.MISSING_CONTEXT, 0.9);
        var decision = policy.decide(input(message), result, true);
        assertEquals("MISSING_CONTEXT", decision.reasonCode());
        assertFalse(decision.message().contains("请明确回复“采用”"));
    }

    @Test
    void outOfStageRequestDoesNotWriteOrBecomeTransportFailure() {
        String message = "直接把整篇正文写完";
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.OUT_OF_SCOPE,
                List.of(intent(message, Type.UNKNOWN, null)), Relation.SINGLE,
                null, Ambiguity.OUT_OF_SCOPE, 0.99);
        assertEquals("OUT_OF_SCOPE", policy.decide(input(message), result, true).reasonCode());
    }

    @Test
    void highConfidenceCannotAdoptWithoutPendingTarget() {
        String message = "采用当前大纲";
        assertEquals("NO_PENDING_OUTLINE", policy.decide(input(message),
                understood(message, Type.ACCEPT_OUTLINE, Relation.SINGLE), false).reasonCode());
    }

    @Test
    void lowConfidenceAsksWithoutTreatingScoreAsCalibratedProbability() {
        String message = "采用当前大纲";
        var result = new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(intent(message, Type.ACCEPT_OUTLINE, "outline:3")),
                Relation.SINGLE, null, null, 0.5);
        assertEquals("LOW_CONFIDENCE", policy.decide(input(message), result, true).reasonCode());
    }

    private static OutlineRoutingInput input(String message) {
        return new OutlineRoutingInput("大纲全文", 3, List.of(2, 3), "user:42", message, List.of());
    }

    private static OutlineUnderstanding understood(String message, Type type, Relation relation) {
        return new OutlineUnderstanding(SCHEMA_VERSION, Status.UNDERSTOOD,
                List.of(intent(message, type, "outline:3")), relation,
                type == Type.REQUEST_OUTLINE_REVISION ? "调整作者提出的内容" : null, null, 0.95);
    }

    private static Intent intent(String message, Type type, String target) {
        return new Intent(type, target, List.of(new Evidence("user:42", message)));
    }
}
