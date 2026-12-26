package com.shinianjava.application.outline.proposal;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.OperationJournal;

import com.shinianjava.agent.harness.*;
import com.shinianjava.application.outline.OutlineToolTrace;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.agent.tool.outline.AcceptedOutlineTool;
import com.shinianjava.agent.tool.outline.SubmitOutlineProposalTool;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.runtime.tool.ToolRunTrace;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/** Locks: requirements -> conversation -> operations -> writing snapshot. Models run outside all locks. */
public final class OutlineProposalService {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final String PROMPT = BuiltinPrompt.OUTLINE_PROPOSAL.text();
    private final WorkService works;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final OutlineVersionService outlines;
    private final ToolLoop loop;
    private final OutlineProposalOperations operations;
    private final int maxInputBytes;
    private final int maxOutlineChars;
    private OperationJournal journal;
    @Autowired(required=false)
    public void useOperationJournal(OperationJournal journal){this.journal=journal;}

    private record Input(Work work,WorkRequirementSnapshot requirements,List<ChatMessage> messages,OutlineVersion target) {}
    private record Frozen(WorkRequirementSnapshot requirements,List<ChatMessage> messages,OutlineReviewSnapshot outlines,String payload) {}
    private record Prepared(OutlineProposalOperations.Operation operation,Frozen frozen) {}

    public OutlineProposalService(WorkService works,WorkConversationService conversations,WorkRequirementService requirements,
            OutlineVersionService outlines,ToolLoop loop,int maxOutlineChars,int capacity,int maxInputBytes) {
        if(maxOutlineChars<=0)throw new IllegalArgumentException("大纲写入预算必须为正数");
        this.maxOutlineChars=maxOutlineChars;
        if(maxInputBytes<=0)throw new IllegalArgumentException("模型输入上限必须为正数");
        this.works=works;this.conversations=conversations;this.requirements=requirements;
        this.outlines=outlines;this.loop=loop;this.operations=new OutlineProposalOperations(capacity);this.maxInputBytes=maxInputBytes;
    }
    public OutlineProposalResponse submit(String work,String conversation,OutlineProposalRequest request) {

        if(journal==null)return submitInternal(work,conversation,request);
        conversations.getForWork(work,conversation);validate(request);
        try{return journal.execute("OUTLINE_PROPOSAL",work,conversation,request.operationId(),request,request.sourceMessageIndex(),OutlineProposalResponse.class,
                value->value.receipt()==null && !"RUNNING".equals(value.outcome()),()->submitInternal(work,conversation,request)).forId(request.operationId());}
        finally{operations.forget(work,conversation,request.operationId());}

    }
    public OutlineProposalResponse submitInternal(String work,String conversation,OutlineProposalRequest request) {
        conversations.getForWork(work,conversation);
        validate(request);
        synchronized(operations) {
            var prior=operations.find(work,conversation,request);
            if(prior!=null)return operations.response(prior,request.operationId(),true);
        }
        Prepared prepared=preflight(()->prepare(work,conversation,request));
        var operation=prepared.operation();
        if(prepared.frozen()==null)return operations.response(operation,request.operationId(),true);
        var frozen=prepared.frozen();
        var accepted=AcceptedOutlineTool.accepted(frozen.outlines());
        var task=new ToolLoop.Task(operation.runId,work,conversation,frozen.payload(),PROMPT,
                List.of(ToolMessage.user(frozen.payload())), SubmitOutlineProposalTool.NAME, "outline-proposal",
                BuiltinPrompt.OUTLINE_PROPOSAL.version(), "submit-outline-proposal-v1",
                OutlineToolTrace.basisVersions(null, accepted==null?null:accepted.version()));
        var tool=new SubmitOutlineProposalTool((content,deadline)->save(operation,frozen,content,deadline),
                maxOutlineChars,loop.limits().maxArgumentsBytes());
        try {
            var result=loop.runUntilSubmitted(task,tool,()->guard(operation,frozen));
            synchronized(operations) {
                if(operation.receipt==null)throw new ToolRunFailure(502,"REQUIRED_TOOL_NOT_USED","FINAL_VERIFY");
                String warning="DEADLINE_EXCEEDED_AFTER_COMMIT".equals(result.trace().stopReason())?result.trace().stopReason():null;
                return operations.finish(operation,submitted(operation,OutlineToolTrace.from(result.trace()),warning));
            }
        } catch(RuntimeException failure) {
            synchronized(operations) {
                ToolRunTrace trace=failure instanceof ToolRunFailure f?f.trace():null;
                // Actual commit receipt wins over tool-output / trace / response preparation failures.
                if(operation.receipt!=null)
                    return operations.finish(operation,submitted(operation,OutlineToolTrace.from(trace,true),"COMMITTED_RESULT_RECOVERED"));
                var diagnosed=diagnose(failure,"RUN");
                return operations.finish(operation,OutlineProposalResponse.failure(request.operationId(),operation.runId,
                        operation.basis,diagnosed.status(),diagnosed.code(),diagnosed.stage(),OutlineToolTrace.from(trace)));
            }
        }
    }
    public OutlineProposalResponse get(String work,String conversation,String operationId) {
        conversations.getForWork(work,conversation);
        if(operationId==null||!operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))
            throw new ToolRunFailure(400,"INVALID_REQUEST","QUERY");
        return journal==null?operations.get(work,conversation,operationId):journal.read("OUTLINE_PROPOSAL",work,conversation,operationId,OutlineProposalResponse.class).forId(operationId);
    }

    private Prepared prepare(String work,String conversation,OutlineProposalRequest request) {
        var required=requirements.getSnapshot(work);
        return requirements.commitIfRequirementsUnchanged(work,required.version(),()->{
            var messages=conversations.getMessages(work,conversation);
            return conversations.commitIfMessagesUnchanged(work,conversation,messages,request.sourceMessageIndex(),()->{
                synchronized(operations) {
                    var prior=operations.find(work,conversation,request);
                    if(prior!=null)return new Prepared(prior,null);
                    operations.requireCapacity();
                    if(request.sourceMessageIndex()!=messages.size()-1)
                        throw new ToolRunFailure(409,"BASIS_CHANGED","PREPARE");
                    var basis=outlines.freezeReview(work);
                    return outlines.commitIfUnchanged(basis,()->{
                        Integer target=basis.target()==null?null:basis.target().version();
                        if(!Objects.equals(target,request.targetOutlineVersion())
                                ||(target==null&&!basis.history().isEmpty()))
                            throw new ToolRunFailure(409,"BASIS_CHANGED","PREPARE");
                        String payload=JSON.writeValueAsString(new Input(works.getById(work),required,messages,basis.target()));
                        if(payload.getBytes(StandardCharsets.UTF_8).length>maxInputBytes)
                            throw new ToolRunFailure(422,"INPUT_TOO_LARGE","PREPARE");
                        var fact=new OutlineProposalResponse.Basis(required.version(),target,request.sourceMessageIndex());
                        var operation=operations.register(work,conversation,request,fact);
                        return new Prepared(operation,new Frozen(required,messages,basis,payload));
                    });
                }
            });
        });
    }
    private void guard(OutlineProposalOperations.Operation operation,Frozen frozen) {
        preflight(()->requirements.commitIfRequirementsUnchanged(operation.work,frozen.requirements().version(),
                ()->conversations.commitIfMessagesUnchanged(operation.work,operation.conversation,frozen.messages(),
                        operation.request.sourceMessageIndex(),()->{outlines.requireUnchanged(frozen.outlines());return null;})));
    }
    private String save(OutlineProposalOperations.Operation operation,Frozen frozen,String content,Runnable deadline) {
        try {
            return requirements.commitIfRequirementsUnchanged(operation.work,frozen.requirements().version(),
                    ()->conversations.commitIfMessagesUnchanged(operation.work,operation.conversation,frozen.messages(),
                            operation.request.sourceMessageIndex(),()->{
                                synchronized(operations) {
                                    if(operation.receipt!=null)return JSON.writeValueAsString(operation.receipt);
                                    return outlines.commitIfUnchanged(frozen.outlines(),()->{
                                        deadline.run();
                                        var saved=outlines.createPendingIfUnchanged(frozen.outlines(),content,operation.request.sourceMessageIndex());
                                        operation.receipt=new OutlineProposalResponse.Receipt(saved.workId(),saved.version(),
                                                saved.status().name(),saved.sourceMessageIndex());
                                        if(journal!=null)journal.checkpoint(submitted(operation,null,"COMMITTED_RESULT_RECOVERED"));
                                        return JSON.writeValueAsString(operation.receipt);
                                    });
                                }
                            }));
        } catch(ResponseStatusException failure) {
            throw new ToolRunFailure(failure.getStatusCode().value()==409?409:500,
                    failure.getStatusCode().value()==409?"BASIS_CHANGED":"PROPOSAL_SAVE_FAILED","COMMIT");
        }
    }
    private static void validate(OutlineProposalRequest request) {
        if(request==null||request.operationId()==null||!request.operationId().matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                ||request.sourceMessageIndex()==null||request.sourceMessageIndex()<0
                ||(request.targetOutlineVersion()!=null&&request.targetOutlineVersion()<=0))
            throw new ToolRunFailure(400,"INVALID_REQUEST","PREPARE");
    }
    private static <T> T preflight(Supplier<T> action) {
        try {return action.get();}catch(ResponseStatusException e){throw diagnose(e,"PREPARE");}
    }
    private static ToolRunFailure diagnose(RuntimeException failure,String stage) {
        if(failure instanceof ToolRunFailure f)return f;
        if(failure instanceof ResponseStatusException f)
            return new ToolRunFailure(f.getStatusCode().value(),f.getStatusCode().value()==409?"BASIS_CHANGED":"INVALID_REQUEST",stage);
        return new ToolRunFailure(500,"PROPOSAL_RUN_FAILED",stage);
    }
    private static OutlineProposalResponse submitted(OutlineProposalOperations.Operation operation,OutlineToolTrace trace,String warning) {
        return new OutlineProposalResponse(operation.request.operationId(),operation.runId,"SUBMITTED",operation.basis,
                operation.receipt,"第"+operation.receipt.proposalVersion()+"版大纲已保存，等待你审阅。",warning,trace,null);
    }
}
