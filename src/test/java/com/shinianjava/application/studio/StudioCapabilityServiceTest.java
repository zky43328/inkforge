package com.shinianjava.application.studio;

import com.shinianjava.agent.skill.SkillCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 删除自定义 Skill / MCP 服务：内置不可删、缺失报冲突、删后从目录消失。 */
class StudioCapabilityServiceTest {
    private static final String MD = "---\nname: my-skill\ndescription: 写作方法\nmetadata:\n  version: 1.0.0\n---\n正文方法";

    private StudioCapabilityService service(Path dir) {
        // works 传 null：删除逻辑不触碰作品列表（setOptions 才需要）
        return new StudioCapabilityService(new SkillCatalog(new DefaultResourceLoader()), null,
                dir.resolve("caps.json").toString());
    }

    @Test
    void deleteCustomSkillRemovesIt(@TempDir Path dir) {
        var svc = service(dir);
        svc.saveSkill(new StudioCapabilityService.CustomSkill("my-skill", MD));
        assertTrue(svc.catalog().skills().stream().anyMatch(s -> s.id().equals("my-skill")));

        var after = svc.deleteSkill("my-skill");

        assertTrue(after.skills().stream().noneMatch(s -> s.id().equals("my-skill")));
    }

    @Test
    void cannotDeleteBuiltinSkill(@TempDir Path dir) {
        var svc = service(dir);
        var failure = assertThrows(ResponseStatusException.class, () -> svc.deleteSkill("zhihu-yanxuan"));
        assertEquals(400, failure.getStatusCode().value());
    }

    @Test
    void deletingMissingSkillIsConflict(@TempDir Path dir) {
        var svc = service(dir);
        var failure = assertThrows(ResponseStatusException.class, () -> svc.deleteSkill("nope"));
        assertEquals(409, failure.getStatusCode().value());
    }

    @Test
    void deletingMissingServerIsConflict(@TempDir Path dir) {
        var svc = service(dir);
        var failure = assertThrows(ResponseStatusException.class, () -> svc.deleteServer("nope"));
        assertEquals(409, failure.getStatusCode().value());
    }

    @Test
    void lengthModeDefaultsToShortAndNormalizes() {
        assertEquals("short", StudioCapabilityService.normalizeLengthMode(null));
        assertEquals("short", StudioCapabilityService.normalizeLengthMode("SHORT"));
        assertEquals("short", StudioCapabilityService.normalizeLengthMode("bogus"));
        assertEquals("long", StudioCapabilityService.normalizeLengthMode("LONG"));
        var twoArg = new StudioCapabilityService.WorkOptions(java.util.List.of(), java.util.List.of());
        assertEquals("short", twoArg.lengthMode(), "两参构造默认 short（兼容旧调用）");
    }
}
