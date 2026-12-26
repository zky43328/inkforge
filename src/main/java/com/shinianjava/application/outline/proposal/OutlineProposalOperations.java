package com.shinianjava.application.outline.proposal;

import com.shinianjava.agent.harness.ToolRunFailure;
import java.util.*;

/** Current-process registry owned by this feature. Never evicts an idempotency record. */
final class OutlineProposalOperations {
    private record Key(String work, String conversation, String id) {}
    private record Source(String work, String conversation, int index) {}
    static final class Operation {
        final String work, conversation, runId = UUID.randomUUID().toString();
        final OutlineProposalRequest request;
        final OutlineProposalResponse.Basis basis;
        OutlineProposalResponse.Receipt receipt;
        OutlineProposalResponse result;
        Operation(String work,String conversation,OutlineProposalRequest request,OutlineProposalResponse.Basis basis) {
            this.work=work;this.conversation=conversation;this.request=request;this.basis=basis;
        }
    }
    private final int capacity;
    synchronized void forget(String work,String conversation,String id){var op=ids.remove(new Key(work,conversation,id));if(op!=null){ids.values().removeIf(value->value==op);sources.values().removeIf(value->value==op);}}
    private final Map<Key,Operation> ids = new HashMap<>();
    private final Map<Source,Operation> sources = new HashMap<>();
    OutlineProposalOperations(int capacity) {
        if(capacity<=0)throw new IllegalArgumentException("提案操作容量必须为正数");
        this.capacity=capacity;
    }
    synchronized Operation find(String work,String conversation,OutlineProposalRequest request) {
        var key=new Key(work,conversation,request.operationId());
        var operation=ids.get(key);
        if(operation==null)operation=sources.get(new Source(work,conversation,request.sourceMessageIndex()));
        if(operation==null)return null;
        if(!operation.request.sourceMessageIndex().equals(request.sourceMessageIndex())
                || !Objects.equals(operation.request.targetOutlineVersion(),request.targetOutlineVersion()))
            throw new ToolRunFailure(409,"OPERATION_MISMATCH","PREPARE");
        if(!ids.containsKey(key)) { requireCapacity(); ids.put(key,operation); }
        return operation;
    }
    synchronized Operation register(String work,String conversation,OutlineProposalRequest request,
                                    OutlineProposalResponse.Basis basis) {
        requireCapacity();
        var operation=new Operation(work,conversation,request,basis);
        ids.put(new Key(work,conversation,request.operationId()),operation);
        sources.put(new Source(work,conversation,request.sourceMessageIndex()),operation);
        return operation;
    }
    synchronized void requireCapacity() {
        if(ids.size()>=capacity)throw new ToolRunFailure(503,"OPERATION_CAPACITY","PREPARE");
    }
    synchronized OutlineProposalResponse response(Operation operation,String id,boolean submitting) {
        if(operation.result!=null)return operation.result.forId(id);
        return new OutlineProposalResponse(id,operation.runId,"RUNNING",operation.basis,null,
                "提案仍在生成，请查询原操作结果",null,null,
                submitting?new OutlineProposalResponse.Error(409,"OPERATION_IN_PROGRESS","RUNNING","提案仍在生成，请查询原操作结果"):null);
    }
    synchronized OutlineProposalResponse get(String work,String conversation,String id) {
        var operation=ids.get(new Key(work,conversation,id));
        if(operation==null)throw new ToolRunFailure(404,"OPERATION_NOT_FOUND","QUERY");
        return response(operation,id,false);
    }
    synchronized OutlineProposalResponse finish(Operation operation,OutlineProposalResponse result) {
        operation.result=result;
        if(operation.receipt==null)sources.remove(new Source(operation.work,operation.conversation,
                operation.request.sourceMessageIndex()),operation);
        return result;
    }
}
