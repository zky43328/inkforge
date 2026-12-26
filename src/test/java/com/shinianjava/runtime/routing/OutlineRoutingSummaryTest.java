package com.shinianjava.runtime.routing;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.agent.routing.outline.classification.OutlineModelOutputException;
import com.shinianjava.writing.outline.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;

class OutlineRoutingSummaryTest {
    @Test void declaresOperationDenominatorsDeduplicatesAliasesAndSeparatesTechnicalFailures() {
        var clarify = recorder("clarify");
        var input = new OutlineRoutingInput("大纲", 1, List.of(1), "user:0", "考虑一下", List.of());
        var understood = new OutlineUnderstanding(SCHEMA_VERSION, Status.AMBIGUOUS,
                List.of(new Intent(Type.UNKNOWN, "outline:1", List.of(new Evidence("user:0", "考虑一下")))),
                Relation.SINGLE, null, Ambiguity.MISSING_CONTEXT, 0.5);
        clarify.input(input, 0.8); clarify.understood(understood);
        clarify.decided(new OutlineRoutingPolicy(0.8).decide(input, understood, true));
        clarify.success(null);
        var malformed = recorder("malformed"); malformed.failure(new OutlineModelOutputException());
        var conflict = recorder("conflict"); conflict.input(input, 0.8);
        conflict.decided(new OutlineAdoptionDecision(OutlineAdoptionAction.ADOPT, "采用", "EXPLICIT_ADOPTION"));
        conflict.failure(new ResponseStatusException(HttpStatus.CONFLICT));
        var running = recorder("running");
        var summary = OutlineRoutingSummary.summarize(List.of(clarify.snapshot(), clarify.snapshot(),
                malformed.snapshot(), conflict.snapshot(), running.snapshot()));
        assertEquals(4, summary.operations());
        assertEquals(1, summary.inProgress());
        assertEquals(3, summary.completed());
        assertEquals(1, summary.succeeded());
        assertEquals(2, summary.failed());
        assertEquals(2, summary.semanticDecisions());
        assertEquals(1, summary.clarifications());
        assertEquals(0.5, summary.clarificationRate());
        assertEquals(1, summary.technicalFailures());
        assertEquals(1, summary.conflicts());
        assertEquals(1.0 / 3.0, summary.technicalFailureRate());
        assertEquals(2.0 / 3.0, summary.failedOperationRate());
        assertTrue(summary.p50Nanos() <= summary.p95Nanos());
    }
    @Test void emptyWindowUsesUnknownRatesAndLatencyRatherThanFakeZeroMeasurements() {
        var empty = OutlineRoutingSummary.summarize(List.of());
        assertEquals(0, empty.operations());
        assertNull(empty.clarificationRate());
        assertNull(empty.technicalFailureRate());
        assertNull(empty.p50Nanos());
        assertNull(empty.p95Nanos());
        assertNull(empty.windowStartedAt());
    }
    private OutlineTraceRecorder recorder(String operation) {
        return new OutlineTraceRecorder("w", "c", operation, 0, 1, null, 0, 1, true);
    }
}
