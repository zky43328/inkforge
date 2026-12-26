package com.shinianjava.application.requirement.change;

import java.util.List;

/** Backend-authored receipt of an already committed replacement, not a new model proposal. */
public record ConfirmedRequirementChange(String questionId, String conversationId, int sourceMessageIndex,
        long previousRequirementVersion, long confirmedRequirementVersion, List<RequirementChange> changes) {
    public ConfirmedRequirementChange { changes = List.copyOf(changes); }
}
