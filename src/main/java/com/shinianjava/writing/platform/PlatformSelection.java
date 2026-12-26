package com.shinianjava.writing.platform;

import java.util.List;
import java.util.Objects;

/** Historical author choice. A later outline adoption does not rewrite this receipt. */
public record PlatformSelection(String workId, long revision, String platformId, String profileId,
                                SkillBinding skill, int acceptedOutlineVersion, long requirementVersion, Source source) {
    public record Resource(String path, String sha256, int bytes) {
        public Resource {
            if (path == null || path.isBlank() || sha256 == null || !sha256.matches("[a-f0-9]{64}") || bytes <= 0)
                throw new IllegalArgumentException("无效的Skill资源引用");
        }
    }
    public record SkillBinding(String skillId, String version, String bundleSha256, List<Resource> resources) {
        public SkillBinding {
            if (skillId == null || skillId.isBlank() || version == null || version.isBlank()
                    || bundleSha256 == null || !bundleSha256.matches("[a-f0-9]{64}")
                    || resources == null || resources.isEmpty())
                throw new IllegalArgumentException("无效的Skill版本引用");
            resources = List.copyOf(resources);
        }
    }
    public record Source(String mode, String conversationId, Integer sourceMessageIndex, String operationId) {
        public Source {
            if (conversationId == null || conversationId.isBlank() || operationId == null
                    || !operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                    || !("OPTION".equals(mode) && sourceMessageIndex == null
                    || "MESSAGE".equals(mode) && sourceMessageIndex != null && sourceMessageIndex >= 0))
                throw new IllegalArgumentException("无效的平台选择来源");
        }
    }
    public PlatformSelection {
        if (workId == null || workId.isBlank() || revision < 1 || platformId == null || platformId.isBlank()
                || profileId == null || profileId.isBlank() || acceptedOutlineVersion < 1 || requirementVersion < 0)
            throw new IllegalArgumentException("无效的平台选择记录");
        Objects.requireNonNull(skill, "Skill引用不能为空");
        Objects.requireNonNull(source, "选择来源不能为空");
    }
}
