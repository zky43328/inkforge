package com.shinianjava.agent.tool.studio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 阶段白名单：只在合法阶段放行对应动作；未知/讨论阶段永远只读。 */
class StudioActionRegistryTest {

    @Test
    void reviewOutlineAllowsAdoptButNotChapterGeneration() {
        var actions = StudioActionRegistry.legalFor("REVIEW_OUTLINE");
        assertTrue(actions.contains(StudioAction.ADOPT_OUTLINE));
        assertTrue(actions.contains(StudioAction.PROPOSE_OUTLINE));
        assertFalse(actions.contains(StudioAction.GENERATE_CHAPTER));
    }

    @Test
    void continueChapterAllowsGenerateButNotAdopt() {
        var actions = StudioActionRegistry.legalFor("CONTINUE_CHAPTER");
        assertTrue(actions.contains(StudioAction.GENERATE_CHAPTER));
        assertFalse(actions.contains(StudioAction.ADOPT_OUTLINE));
        assertFalse(actions.contains(StudioAction.ADOPT_CHAPTER));
    }

    @Test
    void reviewChapterAllowsAdoptChapter() {
        assertTrue(StudioActionRegistry.legalFor("REVIEW_CHAPTER").contains(StudioAction.ADOPT_CHAPTER));
    }

    @Test
    void unknownOrDiscussionStageIsReadOnlyAndNeverWrite() {
        for (var stage : new String[]{null, "DISCUSS_IDEA", "CONFIRM_REQUIREMENT", "CLARIFY_OUTLINE", "SOMETHING_NEW"}) {
            var actions = StudioActionRegistry.legalFor(stage);
            assertTrue(actions.stream().allMatch(a -> a.effect() == StudioAction.Effect.READ),
                    stage + " 阶段不得放行非只读动作");
        }
    }

    @Test
    void everyLegalActionHasStrictSchema() {
        for (var stage : new String[]{"REVIEW_OUTLINE", "SELECT_PLATFORM", "CONTINUE_CHAPTER", "REVIEW_CHAPTER", "MANUSCRIPT"})
            for (var action : StudioActionRegistry.legalFor(stage))
                assertTrue(action.parametersJson().contains("additionalProperties"), action.toolName() + " 需严格 schema");
    }

    @Test
    void byNameResolvesAndRejectsUnknown() {
        assertTrue(StudioActionRegistry.byName("adopt_outline").isPresent());
        assertTrue(StudioActionRegistry.byName("nope").isEmpty());
    }
}
