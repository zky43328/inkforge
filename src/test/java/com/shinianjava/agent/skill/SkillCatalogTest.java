package com.shinianjava.agent.skill;

import com.shinianjava.application.publication.PlatformProfileCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SkillCatalogTest {
    final Map<String, byte[]> files = new HashMap<>();
    SkillCatalogTest() {
        fixture("zhihu-yanxuan", "zhihu_yanxuan", "GENERAL");
        fixture("zhihu-yanxuan-female", "zhihu_yanxuan_female", "FEMALE");
        fixture("zhihu-yanxuan-male", "zhihu_yanxuan_male", "MALE");
    }
    void fixture(String id, String profile, String body) {
        put(id + "/SKILL.md", "---\nname: " + id + "\ndescription: 写作方法\nmetadata:\n  version: 1.0.0\n  platform-id: " + profile + "\n---\n" + body);
        put(id + "/references/format.md", "FORMAT_" + body);
    }
    void put(String path, String text) { files.put("classpath:skills/" + path, text.getBytes(StandardCharsets.UTF_8)); }
    PlatformProfileCatalog catalog() {
        return new PlatformProfileCatalog(skills());
    }
    SkillCatalog skills() {
        return new SkillCatalog(new DefaultResourceLoader() {
            @Override public Resource getResource(String path) {
                byte[] bytes = files.get(path);
                if (bytes != null) return new ByteArrayResource(bytes);
                return path.equals("classpath:skills/catalog.txt") ? super.getResource(path)
                        : new ClassPathResource("missing-test-resource");
            }
        });
    }
    @Test void choosingOneProfileLoadsItsMethodAndFormatWithoutOtherProfiles() {
        var catalog = catalog();
        var female = catalog.load("zhihu_yanxuan_female");
        assertEquals("zhihu-yanxuan-female", female.skillId());
        assertEquals("1.0.0", female.version());
        assertEquals("zhihu_yanxuan", female.platformId());
        assertTrue(female.instructions().contains("FEMALE"));
        assertTrue(female.instructions().contains("FORMAT_FEMALE"));
        assertFalse(female.instructions().contains("GENERAL"));
        assertFalse(female.instructions().contains("FORMAT_MALE"));
        assertEquals(2, female.resources().size());
        assertEquals("zhihu-yanxuan", catalog.load("zhihu_yanxuan").skillId());
        assertEquals("zhihu-yanxuan-male", catalog.load("zhihu_yanxuan_male").skillId());
        assertThrows(UnsupportedOperationException.class, () -> female.resources().clear());
    }
    @Test void bundledProjectResourcesActuallyLoadAllProfiles() {
        var loaded = new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader()));
        assertEquals(3, loaded.options().size());
        assertTrue(loaded.load("zhihu_yanxuan_female").instructions().length() > 100);
        assertEquals("references/format.md", loaded.load("zhihu_yanxuan_male").resources().get(1).path());
    }
    @Test void changingOnlyFormatChangesTheBundleAndResourceDigest() {
        var original = catalog().load("zhihu_yanxuan_female");
        put("zhihu-yanxuan-female/references/format.md", "DIFFERENT_FORMAT");
        var changed = catalog().load("zhihu_yanxuan_female");
        assertEquals(original.resources().get(0).sha256(), changed.resources().get(0).sha256());
        assertNotEquals(original.resources().get(1).sha256(), changed.resources().get(1).sha256());
        assertNotEquals(original.bundleSha256(), changed.bundleSha256());
        assertTrue(changed.instructions().contains("DIFFERENT_FORMAT"));
    }
    @Test void loadedInstructionsAreFrozenWhenTheUnderlyingResourceChanges() {
        var catalog = catalog();
        var before = catalog.load("zhihu_yanxuan");
        put("zhihu-yanxuan/references/format.md", "HOT_CHANGE");
        assertEquals(before, catalog.load("zhihu_yanxuan"));
        assertFalse(before.instructions().contains("HOT_CHANGE"));
    }
    @Test void independentSkillCanBeRegisteredWithoutAPlatformId() {
        put("catalog.txt", "feedback\n");
        put("feedback/SKILL.md", "---\nname: feedback\ndescription: test\nmetadata: {version: 1.0.0}\n---\n写作点评");
        var catalog = skills();
        assertEquals(Set.of("feedback"), catalog.ids());
        assertNull(catalog.load("feedback").skill().platformId());
        assertTrue(catalog.load("feedback").skill().instructions().contains("写作点评"));
        assertThrows(IllegalStateException.class, () -> new PlatformProfileCatalog(catalog));
    }
    @Test void missingRequiredReferenceStopsCatalogCreation() {
        files.remove("classpath:skills/zhihu-yanxuan/references/format.md");
        assertThrows(IllegalStateException.class, this::catalog);
    }
    @ParameterizedTest @ValueSource(strings = {
        "---\nname: wrong\ndescription: test\nmetadata: {version: 1.0.0, platform-id: zhihu_yanxuan}\n---\nbody",
        "---\nname: zhihu-yanxuan\nname: different\ndescription: test\nmetadata: {version: 1.0.0, platform-id: zhihu_yanxuan}\n---\nbody",
        "---\nname: zhihu-yanxuan\ndescription: test\nmetadata: {version: 1.0.0, version: 2.0.0, platform-id: zhihu_yanxuan}\n---\nbody",
        "---\n!!java.util.HashMap {}\n---\nbody",
        "---\nname: zhihu-yanxuan\ndescription: test\nmetadata: {version: 1.0.0, platform-id: zhihu_yanxuan_male}\n---\nbody",
        "---\nname: zhihu-yanxuan\ndescription: test\nmetadata: {platform-id: zhihu_yanxuan}\n---\nbody"
    }) void malformedOrWrongIdentityCannotEnterRuntimeContext(String entry) {
        put("zhihu-yanxuan/SKILL.md", entry);
        assertThrows(IllegalStateException.class, this::catalog);
    }
    @Test void byteLimitCannotBeBypassedWithMultibyteCharacters() {
        put("zhihu-yanxuan/references/format.md", "文".repeat(23000));
        assertThrows(IllegalStateException.class, this::catalog);
    }
    @ParameterizedTest @ValueSource(strings={"../zhihu-yanxuan", "file:///secret", "zhihu-yanxuan", "unknown"})
    void inputCannotBecomeAnArbitraryResourcePath(String id) {
        var catalog = catalog();
        assertThrows(IllegalArgumentException.class, () -> catalog.load(id));
    }
}
