package com.shinianjava.runtime.routing;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.writing.outline.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

import static com.shinianjava.runtime.routing.OutlineRoutingTrace.*;

/** 一个已登记操作对应一个记录器；无 I/O、模型、后台线程和独立持久化。 */
public final class OutlineTraceRecorder implements OutlineRoutingObservation {
    private final String id = UUID.randomUUID().toString();
    private final String workId, conversationId, operationId, clarificationId;
    private final int source, target;
    private final Basis basis;
    private final Instant startedAt = Instant.now();
    private final long started = System.nanoTime();
    private final List<Phase> phases = new ArrayList<>();
    private Status status = Status.RUNNING;
    private long elapsed;
    private OutlineRoutingInput input;
    private Metadata metadata;
    private String policyVersion, raw;
    private Double minimumConfidence;
    private OutlineUnderstanding understanding;
    private OutlineAdoptionDecision decision;
    private Execution execution;
    private boolean rawCaptured, rawTruncated;
    private int modelCalls;

    public OutlineTraceRecorder(String workId, String conversationId, String operationId, int source, int target,
                                String clarificationId, long requirementVersion, int messageCount, boolean hasPending) {
        this.workId = workId; this.conversationId = conversationId; this.operationId = operationId;
        this.source = source; this.target = target; this.clarificationId = clarificationId;
        this.basis = new Basis(requirementVersion, messageCount, hasPending);
    }
    public String id() { return id; }
    public synchronized void input(OutlineRoutingInput value, double threshold) {
        input = value; policyVersion = OutlineRoutingPolicy.VERSION; minimumConfidence = threshold;
    }
    @Override public synchronized void metadata(Metadata value) { metadata = value; }
    @Override public synchronized void rawOutput(String value) {
        rawCaptured = true;
        rawTruncated = value != null && value.length() > 32769;
        raw = rawTruncated ? value.substring(0, 32769) : value;
    }
    public synchronized void understood(OutlineUnderstanding value) { understanding = value; }
    public synchronized void decided(OutlineAdoptionDecision value) { decision = value; }
    @Override public <T> T measure(String phase, Supplier<T> action) {
        long start = System.nanoTime();
        synchronized (this) {
            if (phase.equals("MODEL_CALL") || phase.equals("DISCUSSION_MODEL_CALL") || phase.equals("REVISION_MODEL_CALL")) modelCalls++;
        }
        boolean succeeded = false;
        try { T result = action.get(); succeeded = true; return result; }
        finally { synchronized (this) { phases.add(new Phase(phase, System.nanoTime() - start, succeeded)); } }
    }
    public synchronized void success(OutlineVersion version) {
        success(version, false);
    }
    public synchronized void success(OutlineVersion version, boolean replied) {
        status = Status.SUCCEEDED; elapsed = System.nanoTime() - started;
        String outcome = version == null ? (replied ? "REPLIED" : "NO_WRITE")
                : version.status() == OutlineVersionStatus.ACCEPTED ? "ADOPTED" : "CREATED_PENDING";
        execution = new Execution(outcome, version == null ? null : version.version(), null, false, false);
    }
    public synchronized void failure(RuntimeException error) {
        status = Status.FAILED; elapsed = System.nanoTime() - started;
        execution = new Execution("FAILED", null, errorCode(error),
                causedBy(error, HttpTimeoutException.class), causedBy(error, InterruptedException.class));
    }
    public synchronized OutlineRoutingTrace snapshot() {
        return new OutlineRoutingTrace(id, workId, conversationId, operationId, source, target, clarificationId,
                startedAt, status, status == Status.RUNNING ? System.nanoTime() - started : elapsed,
                basis, input == null ? null : Selection.from(input), input, metadata, policyVersion, minimumConfidence, understanding, decision, execution,
                raw, rawCaptured, rawTruncated, modelCalls, new Usage(null, null, null, null), phases);
    }
    private static String errorCode(RuntimeException error) {
        if (error instanceof OutlineModelOutputException) return "MODEL_OUTPUT_INVALID";
        if (error instanceof ModelCallException) return "MODEL_CALL_FAILED";
        if (error instanceof ResponseStatusException response) {
            return switch (response.getStatusCode().value()) {
                case 409 -> "CONFLICT";
                case 400 -> "INVALID_REQUEST";
                case 503 -> "CAPACITY_EXCEEDED";
                default -> causedBy(error, IOException.class) ? "SAVE_FAILED" : "EXECUTION_FAILED";
            };
        }
        return causedBy(error, IOException.class) ? "SAVE_FAILED" : "EXECUTION_FAILED";
    }
    private static boolean causedBy(Throwable error, Class<? extends Throwable> kind) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null && seen.add(current); current = current.getCause()) {
            if (kind.isInstance(current)) return true;
        }
        return false;
    }
}
