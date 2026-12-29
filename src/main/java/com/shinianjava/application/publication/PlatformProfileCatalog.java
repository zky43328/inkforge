package com.shinianjava.application.publication;

import com.shinianjava.agent.skill.LoadedSkill;
import com.shinianjava.agent.skill.SkillCatalog;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Platform choices bind existing Skills to the publication contract. */
@Component
public final class PlatformProfileCatalog {
    public record Option(String profileId, String label, String description) {}
    private record Profile(String id, String skillId, String label, String description) {}
    private static final String PLATFORM = "zhihu_yanxuan";
    private static final List<Profile> PROFILES = List.of(
            new Profile(PLATFORM, "zhihu-yanxuan", "知乎盐选·通用", "通用短篇经验写法"),
            new Profile("zhihu_yanxuan_female", "zhihu-yanxuan-female", "知乎盐选·女频", "侧重人物立场和情绪推进"),
            new Profile("zhihu_yanxuan_male", "zhihu-yanxuan-male", "知乎盐选·男频", "侧重事件与行动推进"));
    private final Map<String, LoadedSkill> skills;

    public PlatformProfileCatalog(SkillCatalog catalog) {
        var loaded = new LinkedHashMap<String, LoadedSkill>();
        for (var profile : PROFILES) {
            try {
                var bundle = catalog.load(profile.skillId());
                if (!profile.id().equals(bundle.metadata("platform-id"))) {
                    throw new IllegalArgumentException("Skill 未声明对应的平台配置");
                }
                var skill = bundle.skill();
                loaded.put(profile.id(), new LoadedSkill(skill.skillId(), skill.version(), PLATFORM, profile.id(),
                        skill.resources(), skill.bundleSha256(), skill.instructions(), skill.applies()));
            } catch (IllegalArgumentException failure) {
                throw new IllegalStateException("平台 Skill 不可用：" + profile.id(), failure);
            }
        }
        skills = Map.copyOf(loaded);
    }

    public List<Option> options() {
        return PROFILES.stream().map(p -> new Option(p.id(), p.label(), p.description())).toList();
    }

    public LoadedSkill load(String profileId) {
        var skill = skills.get(profileId);
        if (skill == null) throw new IllegalArgumentException("未支持的平台写作配置");
        return skill;
    }
}
