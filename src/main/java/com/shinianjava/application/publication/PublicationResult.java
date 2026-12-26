package com.shinianjava.application.publication;

import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.agent.routing.platform.PlatformSelectionDecision;

public record PublicationResult(String operationId, String outcome, PlatformSelection receipt,
                                String message, Error error, Interpretation interpretation) {
    public record Interpretation(String schemaVersion, String promptVersion, String modelName, int sourceMessageIndex,
                                 PublicationSetup.Basis basis, PlatformSelectionDecision decision) {}
    public PublicationResult(String operationId, String outcome, PlatformSelection receipt, String message, Error error) {
        this(operationId, outcome, receipt, message, error, null);
    }
    public PublicationResult forId(String id) { return new PublicationResult(id, outcome, receipt, message, error, interpretation); }
    public PublicationResult withInterpretation(Interpretation value) {
        return new PublicationResult(operationId, outcome, receipt, message, error, value);
    }
    public record Error(int status, String code, String stage, String message) {}
    public int httpStatus() { return error == null ? 200 : error.status(); }
    public static PublicationResult failed(String id, PublicationFailure failure) {
        return new PublicationResult(id, "FAILED", null, failure.getMessage(),
                new Error(failure.status(), failure.code(), failure.stage(), failure.getMessage()));
    }
}
