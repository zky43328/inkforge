package com.shinianjava.writing.requirement;

import java.util.List;

public record WorkRequirementSnapshot(
        String workId,
        long version,
        List<WorkRequirement> requirements
) {
    public WorkRequirementSnapshot {
        requirements = List.copyOf(requirements);
    }
}
