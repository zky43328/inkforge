package com.shinianjava.agent.skill;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** skill 的 metadata.applies（适用环节）解析与校验。 */
class SkillAppliesTest {
    private static String md(String appliesLine) {
        return "---\nname: my-skill\ndescription: 写作方法\nmetadata:\n  version: 1.0.0\n" + appliesLine + "---\n正文方法";
    }

    @Test
    void parsesAppliesStages() {
        var skill = SkillCatalog.readCustom("my-skill", md("  applies: [chapter, hook]\n"));
        assertEquals(List.of("chapter", "hook"), skill.applies());
    }

    @Test
    void rejectsUnknownStage() {
        assertThrows(IllegalArgumentException.class,
                () -> SkillCatalog.readCustom("my-skill", md("  applies: [chapter, bogus]\n")));
    }

    @Test
    void rejectsEmptyApplies() {
        assertThrows(IllegalArgumentException.class,
                () -> SkillCatalog.readCustom("my-skill", md("  applies: []\n")));
    }

    @Test
    void missingAppliesMeansUniversal() {
        assertTrue(SkillCatalog.readCustom("my-skill", md("")).applies().isEmpty());
    }
}
