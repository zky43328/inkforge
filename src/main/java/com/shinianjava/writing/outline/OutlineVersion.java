package com.shinianjava.writing.outline;

import java.util.Objects;

/**
 * 作品大纲的一个不可变历史版本。
 */
public record OutlineVersion(
        String workId,
        int version,
        String content,
        OutlineVersionStatus status,
        int sourceMessageIndex
) {
    public OutlineVersion {
        if (workId == null || workId.isBlank()) {
            throw new IllegalArgumentException("作品编号不能为空");
        }
        if (version <= 0) {
            throw new IllegalArgumentException("大纲版本号必须大于 0");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("大纲内容不能为空");
        }
        Objects.requireNonNull(status, "大纲状态不能为空");
        if (sourceMessageIndex < 0) {
            throw new IllegalArgumentException("来源消息下标不能小于 0");
        }
    }
}
