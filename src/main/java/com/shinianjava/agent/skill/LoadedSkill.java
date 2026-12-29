package com.shinianjava.agent.skill;

import java.util.List;

/** Exact immutable bundle prepared by the backend, not a model claim. */
public record LoadedSkill(String skillId, String version, String platformId, String profileId,
                          List<Resource> resources, String bundleSha256, String instructions, List<String> applies) {
    public record Resource(String path, String sha256, int bytes) {}
    public LoadedSkill {
        resources = List.copyOf(resources);
        applies = List.copyOf(applies);
    }
}
