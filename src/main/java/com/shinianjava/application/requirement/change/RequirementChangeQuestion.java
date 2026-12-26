package com.shinianjava.application.requirement.change;

import java.util.List;

public record RequirementChangeQuestion(String id, String workId, String conversationId,
        long requirementVersion, int sourceMessageIndex, int questionMessageIndex,
        List<RequirementChange> changes) {
    public RequirementChangeQuestion { changes=List.copyOf(changes); }
}
