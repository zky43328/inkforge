package com.shinianjava.writing.outline;

import java.util.List;
import java.util.Objects;

/**
 * 分类开始前冻结的本作品大纲依据。记录不可变版本，不在模型返回后重新选择目标。
 * 会话消息和要求版本由应用协调层另行冻结、复核。
 */
public record OutlineReviewSnapshot(String workId, List<OutlineVersion> history) {

    public OutlineReviewSnapshot {
        Objects.requireNonNull(workId, "作品标识不能为空");
        history = List.copyOf(history);
        if (history.stream().anyMatch(item -> !workId.equals(item.workId()))) {
            throw new IllegalArgumentException("大纲依据不能包含其他作品的版本");
        }
    }

    public OutlineVersion pendingTarget() {
        OutlineVersion pending = latestWithStatus(OutlineVersionStatus.PENDING_REVIEW);
        OutlineVersion accepted = latestWithStatus(OutlineVersionStatus.ACCEPTED);
        return pending != null && (accepted == null || pending.version() > accepted.version())
                ? pending : null;
    }

    public OutlineVersion target() {
        OutlineVersion pending = pendingTarget();
        return pending != null ? pending : latestWithStatus(OutlineVersionStatus.ACCEPTED);
    }

    public String currentOutline() {
        OutlineVersion target = target();
        return target == null ? "" : target.content();
    }

    private OutlineVersion latestWithStatus(OutlineVersionStatus status) {
        for (int index = history.size() - 1; index >= 0; index--) {
            if (history.get(index).status() == status) return history.get(index);
        }
        return null;
    }
}
