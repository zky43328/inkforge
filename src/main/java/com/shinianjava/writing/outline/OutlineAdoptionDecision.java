package com.shinianjava.writing.outline;

public record OutlineAdoptionDecision(
        OutlineAdoptionAction action,
        String message,
        String reasonCode
) {
    public OutlineAdoptionDecision(OutlineAdoptionAction action, String message) {
        this(action, message, "LEGACY_V1");
    }
}
