package com.shinianjava.agent.context;

import com.shinianjava.agent.skill.LoadedSkill;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 多 skill 按环节注入：大纲只注 outline 类、正文注 body 类、讨论不注、applies 空=通用。 */
class StudioTurnResourcesTest {
    private static final JsonMapper JSON = new JsonMapper();

    private static LoadedSkill skill(String id, List<String> applies) {
        return new LoadedSkill(id, "1.0.0", null, null, List.of(), "sha-" + id, "INSTR-" + id, applies);
    }

    private static StudioTurnResources res(LoadedSkill... skills) {
        return new StudioTurnResources(null, List.of(skills), Map.of(), Map.of());
    }

    private static String modelJson(StudioTurnResources r, StudioTurnResources.Purpose purpose) {
        try (var scope = r.open()) {
            return StudioTurnResources.modelJson(JSON, Map.of("fact", "x"), purpose);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void outlineInjectsOnlyOutlineApplicableSkills() {
        var r = res(skill("a", List.of("outline")), skill("b", List.of("chapter")));
        var out = modelJson(r, StudioTurnResources.Purpose.OUTLINE_GENERATION);
        assertTrue(out.contains("\"a\""), "outline 类应注入");
        assertFalse(out.contains("\"b\""), "chapter 类不应进大纲");
        assertTrue(out.contains("authorSelectedOutlineSkill"), "大纲环节保留兼容字段");
    }

    @Test
    void chapterInjectsBodySkillsNotOutlineOnly() {
        var r = res(skill("a", List.of("outline")), skill("b", List.of("hook")));
        var out = modelJson(r, StudioTurnResources.Purpose.CHAPTER_GENERATION);
        assertTrue(out.contains("\"b\""), "正文类应注入");
        assertFalse(out.contains("\"a\""), "纯 outline 类不进正文");
        assertFalse(out.contains("authorSelectedOutlineSkill"), "非大纲环节不加兼容字段");
    }

    @Test
    void referenceInjectsNoSkill() {
        var out = modelJson(res(skill("a", List.of("outline"))), StudioTurnResources.Purpose.REFERENCE);
        assertFalse(out.contains("authorSelectedSkills"));
        assertFalse(out.contains("authorSelectedOutlineSkill"));
    }

    @Test
    void emptyAppliesMeansUniversal() {
        var r = res(skill("u", List.of()));
        assertTrue(modelJson(r, StudioTurnResources.Purpose.OUTLINE_GENERATION).contains("\"u\""));
        assertTrue(modelJson(r, StudioTurnResources.Purpose.CHAPTER_GENERATION).contains("\"u\""));
    }

    @Test
    void usageOnlyReportsSkillsActuallyInjectedForTheStage() {
        var r = res(skill("outline-s", List.of("outline")), skill("hook-s", List.of("hook")));
        try (var scope = r.open()) {
            StudioTurnResources.modelJson(JSON, Map.of("fact", "x"), StudioTurnResources.Purpose.OUTLINE_GENERATION);
            var usage = r.usage(null);
            assertNotNull(usage);
            assertTrue(usage.skillUses().stream().anyMatch(s -> s.id().equals("outline-s")), "大纲回执应记 outline 类");
            assertTrue(usage.skillUses().stream().noneMatch(s -> s.id().equals("hook-s")), "仅正文的 hook 不应进大纲回执");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
