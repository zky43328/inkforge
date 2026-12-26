package com.shinianjava.application.publication;

import com.shinianjava.application.persistence.OperationJournal;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Current-process identities. No eviction or claim of cross-restart recovery. */
final class PublicationOperations {
    private record Key(String work, String conversation, String id) {}
    private record Source(String work, String conversation, int index) {}
    static final class Operation {
        final PublicationRequest request;
        final Source source;
        PublicationResult.Interpretation interpretation;
        PublicationResult result;
        Operation(PublicationRequest request, Source source) { this.request = request; this.source = source; }
    }
    private final Map<Key, Operation> entries = new HashMap<>();
    private final Map<Source, Operation> sources = new HashMap<>();
    private final int capacity;
    private OperationJournal journal;
    synchronized void useJournal(OperationJournal value){journal=value;}
    synchronized void forget(String work,String conversation,String id){var op=entries.remove(new Key(work,conversation,id));if(op!=null){entries.values().removeIf(value->value==op);sources.values().removeIf(value->value==op);}}
    PublicationOperations(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("操作容量必须为正数");
        this.capacity = capacity;
    }
    synchronized Operation find(String work, String conversation, PublicationRequest request) {
        var key = new Key(work, conversation, request.operationId());
        var prior = entries.get(key);
        if (prior == null && "MESSAGE".equals(request.input().type()))
            prior = sources.get(new Source(work, conversation, request.input().sourceMessageIndex()));
        if (prior != null && !samePayload(prior.request, request))
            throw new PublicationFailure(409, "OPERATION_MISMATCH", "PREPARE");
        if (prior != null && !entries.containsKey(key)) {
            requireCapacity();
            entries.put(key, prior);
        }
        return prior;
    }
    synchronized Operation begin(String work, String conversation, PublicationRequest request) {
        requireCapacity();
        Source source = "MESSAGE".equals(request.input().type())
                ? new Source(work, conversation, request.input().sourceMessageIndex()) : null;
        var operation = new Operation(request, source);
        entries.put(new Key(work, conversation, request.operationId()), operation);
        if (source != null) sources.put(source, operation);
        return operation;
    }
    synchronized PublicationResult response(Operation operation, String id, boolean posting) {
        if (operation.result != null) return operation.result.forId(id);
        var failure = new PublicationFailure(409, "OPERATION_IN_PROGRESS", "RUNNING");
        return new PublicationResult(id, "RUNNING", null, failure.getMessage(),
                posting ? new PublicationResult.Error(409, failure.code(), failure.stage(), failure.getMessage()) : null,
                operation.interpretation);
    }
    synchronized PublicationResult get(String work, String conversation, String id) {
        var operation = entries.get(new Key(work, conversation, id));
        if (operation == null) throw new PublicationFailure(404, "OPERATION_NOT_FOUND", "QUERY");
        return response(operation, id, false);
    }
    synchronized PublicationResult finish(Operation operation, PublicationResult result) {
        operation.result = result.withInterpretation(operation.interpretation);
        if (operation.source != null && "FAILED".equals(result.outcome())
                && (result.error() == null || !"COMMIT_RESULT_UNKNOWN".equals(result.error().code())))
            sources.remove(operation.source, operation);
        if(journal!=null && org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())journal.checkpoint(operation.result);
        return operation.result;
    }
    private void requireCapacity() {
        if (entries.size() >= capacity) throw new PublicationFailure(503, "OPERATION_CAPACITY", "PREPARE");
    }
    private static boolean samePayload(PublicationRequest first, PublicationRequest second) {
        return Objects.equals(first.expectedOutlineVersion(), second.expectedOutlineVersion())
                && Objects.equals(first.expectedRequirementVersion(), second.expectedRequirementVersion())
                && Objects.equals(first.expectedSelectionRevision(), second.expectedSelectionRevision())
                && Objects.equals(first.input(), second.input());
    }
}
