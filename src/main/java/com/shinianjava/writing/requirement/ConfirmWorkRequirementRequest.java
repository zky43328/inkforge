package com.shinianjava.writing.requirement;

public record ConfirmWorkRequirementRequest(
        String value,
        String sourceConversationId,
        Integer sourceMessageIndex
) {
}
