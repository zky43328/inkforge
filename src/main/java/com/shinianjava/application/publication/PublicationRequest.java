package com.shinianjava.application.publication;

public record PublicationRequest(String operationId, Integer expectedOutlineVersion,
                                 Long expectedRequirementVersion, Long expectedSelectionRevision, Input input) {
    public record Input(String type, String profileId, Integer sourceMessageIndex) {}
}
