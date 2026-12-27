package com.shinianjava.agent.skill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 外部技能目录接入：放置 SKILL.md(+references) 于外部目录即可被装载，且保留严格校验。 */
class SkillCatalogExternalTest {

    private static void writeSkill(Path root, String id) throws IOException {
        Path dir = root.resolve(id);
        Files.createDirectories(dir.resolve("references"));
        Files.writeString(dir.resolve("SKILL.md"), """
                ---
                name: %s
                description: 外部测试技能
                metadata:
                  version: 1.0.0
                ---

                # 外部技能正文
                这是外部目录接入的测试技能方法。
                """.formatted(id));
        Files.writeString(dir.resolve("references/spec.md"), "# 参考\n格式参考内容。");
    }

    @Test
    void loadsSkillFromExternalDirectory(@TempDir Path externalDir) throws IOException {
        writeSkill(externalDir, "my-external-skill");
        var catalog = new SkillCatalog(new DefaultResourceLoader(), externalDir.toString());
        assertTrue(catalog.ids().contains("my-external-skill"), "外部技能应被装载");
        var bundle = catalog.load("my-external-skill");
        assertEquals("1.0.0", bundle.skill().version());
        assertTrue(bundle.skill().instructions().contains("外部技能正文"));
        assertTrue(bundle.skill().instructions().contains("格式参考内容"), "references 应被并入 instructions");
    }

    @Test
    void singleArgConstructorIgnoresExternalDirectory(@TempDir Path externalDir) throws IOException {
        writeSkill(externalDir, "ignored-skill");
        // 单参构造（旧用法/单测）不扫描外部目录：即使目录里有技能也不会加载
        var catalog = new SkillCatalog(new DefaultResourceLoader());
        assertTrue(catalog.ids().stream().noneMatch(id -> id.equals("ignored-skill")));
    }

    @Test
    void rejectsExternalSkillIdConflictingWithBuiltin(@TempDir Path externalDir) throws IOException {
        writeSkill(externalDir, "zhihu-yanxuan"); // 与内置冲突
        assertThrows(IllegalArgumentException.class,
                () -> new SkillCatalog(new DefaultResourceLoader(), externalDir.toString()));
    }

    @Test
    void rejectsExternalSkillWithMismatchedFrontmatter(@TempDir Path externalDir) throws IOException {
        Path dir = externalDir.resolve("bad-skill");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), """
                ---
                name: different-name
                description: 名称与目录不一致
                metadata:
                  version: 1.0.0
                ---
                正文。
                """);
        assertThrows(IllegalStateException.class,
                () -> new SkillCatalog(new DefaultResourceLoader(), externalDir.toString()));
    }
}
