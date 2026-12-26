package com.shinianjava.application.discussion.creation;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.DialogueAgent;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.application.persistence.OperationJournal;

import com.shinianjava.application.outline.generation.*;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.application.requirement.change.RequirementChangeRegistry;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.work.WorkService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 首稿前讨论的单步协调，不是完整Agent循环。
 * 要求→会话→操作状态→大纲快照；判断及生成均在提交锁外。
 * 只在进程内保留最多1024个操作／成功别名，不承诺重启恢复。
 */
@Service
public class CreativeTurnService {
    private final WorkService works;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final OutlineVersionService versions;
    private final CreativeTurnInterpreter interpreter;
    private final FirstOutlineGenerationService generation;
    private final RequirementChangeRegistry questions;
    private final Object stateLock = new Object();
    private final Map<Key, Operation> operations = new HashMap<>();
    private final Map<Source, Operation> bySource = new HashMap<>();
    private OperationJournal journal;
    @Autowired(required=false)
    public void useOperationJournal(OperationJournal journal){this.journal=journal;}


    public CreativeTurnService(WorkService works, WorkConversationService conversations,
            WorkRequirementService requirements, OutlineVersionService versions,
            CreativeTurnInterpreter interpreter, FirstOutlineGenerationService generation,
            RequirementChangeRegistry questions) {
        this.works=works; this.conversations=conversations; this.requirements=requirements;
        this.versions=versions; this.interpreter=interpreter; this.generation=generation;
        this.questions=questions;
    }

    public CreativeTurnResult advance(String workId, String conversationId, CreativeTurnRequest request) {
        return advance(workId,conversationId,request,null,null,null);
    }
    public CreativeTurnResult advanceForStudio(String workId, String conversationId, CreativeTurnRequest request,
                                               DialogueAgent dialogue) {
        return advance(workId, conversationId, request, null, null, dialogue);
    }

    /** Continue from a saved confirmation checkpoint without silently substituting newer context. */
    public CreativeTurnResult advanceFromSnapshot(String conversationId,CreativeTurnRequest request,
            FirstOutlineInput input,OutlineReviewSnapshot basis){
        if(input==null || input.work()==null || input.requirements()==null || basis==null
                || !input.work().id().equals(input.requirements().workId())
                || !input.work().id().equals(basis.workId()))
            throw conflict("创作讨论冻结依据无效");
        return advance(input.work().id(),conversationId,request,input,basis,null);
    }
    private CreativeTurnResult advance(String workId,String conversationId,CreativeTurnRequest request,
            FirstOutlineInput frozen,OutlineReviewSnapshot frozenBasis,DialogueAgent dialogue){

        if(journal==null)return advanceInternal(workId,conversationId,request,frozen,frozenBasis,dialogue);
        conversations.getForWork(workId,conversationId);validate(request);
        if(frozen!=null)requirements.commitIfRequirementsUnchanged(workId,frozen.requirements().version(),
                ()->conversations.commitIfMessagesUnchanged(workId,conversationId,frozen.messages(),()->{versions.requireUnchanged(frozenBasis);return null;}));
        try{return journal.execute("CREATIVE_TURN",workId,conversationId,request.operationId(),request,request.sourceMessageIndex(),CreativeTurnResult.class,
                ()->advanceInternal(workId,conversationId,request,frozen,frozenBasis,dialogue));}
        finally{synchronized(stateLock){var op=operations.remove(new Key(workId,conversationId,request.operationId()));
            if(op!=null){operations.values().removeIf(value->value==op);bySource.values().removeIf(value->value==op);}}}

    }
    private CreativeTurnResult advanceInternal(String workId,String conversationId,CreativeTurnRequest request,
            FirstOutlineInput frozen,OutlineReviewSnapshot frozenBasis,DialogueAgent dialogue){
        conversations.getForWork(workId, conversationId);
        validate(request);
        var key = new Key(workId, conversationId, request.operationId());
        var source = new Source(workId, conversationId, request.sourceMessageIndex());
        if(frozen==null) synchronized (stateLock) {
            var previous=operations.get(key);
            if (previous!=null) return replay(previous,request);
            var sameSource=bySource.get(source);
            if (sameSource!=null) return alias(key,sameSource,request);
        }
        var required=frozen==null?requirements.getSnapshot(workId):frozen.requirements();
        var messages=frozen==null?conversations.getMessages(workId,conversationId):frozen.messages();
        if (request.sourceMessageIndex()!=messages.size()-1
                || !"user".equals(messages.get(request.sourceMessageIndex()).role()))
            throw conflict("必须指定当前会话最后一条作者消息");
        var input=(frozen==null?new FirstOutlineInput(works.getById(workId),required,messages):frozen)
                .withMemory(conversations.prepareMemory(workId,conversationId,messages));
        var basis=frozenBasis==null?versions.freezeReview(workId):frozenBasis;
        var operation=requirements.commitIfRequirementsUnchanged(workId,required.version(),
                () -> conversations.commitIfMessagesUnchanged(workId,conversationId,messages,
                        request.sourceMessageIndex(),() -> {
                            synchronized (stateLock) {
                                versions.requireUnchanged(basis);
                                var previous=operations.get(key);
                                if(previous!=null){replay(previous,request);return previous;}
                                var sameSource=bySource.get(source);
                                if(sameSource!=null){alias(key,sameSource,request);return sameSource;}
                                if(!basis.history().isEmpty())
                                    throw conflict("已有大纲，请使用明确版本的大纲审阅入口");
                                return versions.commitIfUnchanged(basis,() -> {
                                    capacity();
                                    var created=new Operation(request,input,basis);
                                    operations.put(key,created);bySource.put(source,created);
                                    return created;
                                });
                            }
                        }));
        synchronized(stateLock){if(operation.result!=null)return operation.result;}
        try {
            CreativeTurnDecision decision;
            try {
                decision = interpreter.interpret(operation.input);
            } catch (ModelCallException failure) {
                if (dialogue == null || !invalidDecision(failure)) throw failure;
                return discussWithoutDecision(workId, conversationId, operation, dialogue, failure);
            }
            if(decision.action()==CreativeTurnDecision.Action.GENERATE_OUTLINE){
                // 固定子操作ID；不允许首稿服务重新获取变化后的最新上下文。
                String childId="turn:"+UUID.nameUUIDFromBytes(request.operationId().getBytes(StandardCharsets.UTF_8));
                var outline=generation.generateFromSnapshot(conversationId,
                        new GenerateFirstOutlineRequest(childId,request.sourceMessageIndex()),
                        operation.input,operation.basis);
                synchronized(stateLock){
                    operation.result=new CreativeTurnResult(decision,null,outline,null);
                    return operation.result;
                }
            }
            var discussion = dialogue != null && (decision.action() == CreativeTurnDecision.Action.DISCUSS
                    || decision.action() == CreativeTurnDecision.Action.ASK_DETAILS)
                    ? dialogue.respond(new DialogueContext(input.work(), conversationId, required, basis, messages,input.memory()),
                        decision.action() == CreativeTurnDecision.Action.ASK_DETAILS
                            ? com.shinianjava.agent.harness.DiscussionTask.CREATIVE_CLARIFICATION
                            : com.shinianjava.agent.harness.DiscussionTask.CREATIVE_DISCUSSION,
                        () -> requirements.commitIfRequirementsUnchanged(workId, required.version(),
                            () -> conversations.commitIfMessagesUnchanged(workId, conversationId, messages,
                                request.sourceMessageIndex(), () -> { versions.requireUnchanged(basis); return null; })))
                    : null;
            return requirements.commitIfRequirementsUnchanged(workId,required.version(),
                    () -> conversations.commitIfMessagesUnchanged(workId,conversationId,messages,
                            request.sourceMessageIndex(),() -> {
                                synchronized(stateLock){
                                    return versions.commitIfUnchanged(basis,() -> {
                                        if(decision.action()==CreativeTurnDecision.Action.ASK_REQUIREMENT_CHANGE){
                                            String changes=decision.requirementChanges().stream()
                                                    .map(c->c.key()+": "+c.oldValue()+" → "+c.newValue())
                                                    .collect(java.util.stream.Collectors.joining("\n"));
                                            var published=questions.publish(input,conversationId,basis,decision.requirementChanges(),
                                                    ()->conversations.addAssistantMessage(workId,conversationId,messages.size(),
                                                            decision.reply()+"\n拟确认的要求变更（整组确认后生效）：\n"+changes));
                                            operation.result=new CreativeTurnResult(decision,published.reply(),null,published.question());
                                            return journal==null?operation.result:journal.checkpoint(operation.result);
                                        }
                                        if (discussion != null) dialogue.requireWithinDeadline(discussion);
                                        var reply=conversations.addAssistantMessage(workId,conversationId,messages.size(),
                                                discussion == null ? decision.reply() : discussion.text());
                                        operation.result=new CreativeTurnResult(decision,reply,null,null,
                                                discussion == null ? null : discussion.trace());
                                        return journal==null?operation.result:journal.checkpoint(operation.result);
                                    });
                                }
                            }));
        } catch(RuntimeException failure){
            synchronized(stateLock){operation.failure=failure;bySource.remove(source,operation);}
            throw failure;
        }
    }
    /** An invalid decision grants no permission. Keep the current author message and answer in conversation only. */
    private CreativeTurnResult discussWithoutDecision(String workId, String conversationId, Operation operation,
            DialogueAgent dialogue, ModelCallException failure) {
        var input = operation.input;
        var basis = operation.basis;
        int source = operation.request.sourceMessageIndex();
        var context = new DialogueContext(input.work(), conversationId, input.requirements(), basis, input.messages(),input.memory());
        String text = dialogue.replyWithoutTools(context, com.shinianjava.agent.harness.DiscussionTask.UNVALIDATED_DECISION,
                () -> requirements.commitIfRequirementsUnchanged(workId, input.requirements().version(),
                        () -> conversations.commitIfMessagesUnchanged(workId, conversationId, input.messages(), source,
                                () -> { versions.requireUnchanged(basis); return null; })));
        return requirements.commitIfRequirementsUnchanged(workId, input.requirements().version(),
                () -> conversations.commitIfMessagesUnchanged(workId, conversationId, input.messages(), source, () -> {
                    synchronized (stateLock) {
                        return versions.commitIfUnchanged(basis, () -> {
                            var reply = conversations.addAssistantMessage(workId, conversationId, input.messages().size(), text);
                            operation.result = new CreativeTurnResult(null, reply, null, null, null, failure.failureCode());
                            return journal == null ? operation.result : journal.checkpoint(operation.result);
                        });
                    }
                }));
    }

    private static boolean invalidDecision(ModelCallException failure) {
        if (failure.stage() != ModelCallException.Stage.CREATIVE_DECISION) return false;
        return switch (failure.failureCode()) {
            case OUTPUT_TRUNCATED, EMPTY_MODEL_OUTPUT, INVALID_DECISION_JSON, INVALID_DECISION_FIELDS, INVALID_DECISION_SCHEMA,
                    INVALID_DECISION_ACTION, INVALID_DECISION_VALUE, INVALID_DECISION_REPLY,
                    INVALID_DECISION_EVIDENCE, INVALID_REQUIREMENT_CHANGE, REQUIREMENT_KEY_UNKNOWN,
                    REQUIREMENT_KEY_DUPLICATE, REQUIREMENT_KEYS_ACTION_MISMATCH, REQUIREMENT_KEYS_NOT_ARRAY,
                    REQUIREMENT_CHANGES_NOT_ARRAY, REQUIREMENT_OLD_VALUE_MISMATCH, REQUIREMENT_VALUE_UNCHANGED,
                    REQUIREMENT_CHANGE_QUOTE_MISMATCH, REQUIREMENT_CHANGE_KEY_DUPLICATE,
                    REQUIREMENT_CHANGE_KEYS_MISMATCH -> true;
            default -> false;
        };
    }

    private CreativeTurnResult alias(Key key,Operation operation,CreativeTurnRequest request){
        var result=replay(operation,request);capacity();operations.put(key,operation);return result;
    }
    private CreativeTurnResult replay(Operation operation,CreativeTurnRequest request){
        if(!operation.request.sourceMessageIndex().equals(request.sourceMessageIndex()))
            throw conflict("操作ID已绑定其他作者消息");
        if(operation.failure!=null)throw operation.failure;
        if(operation.result==null)throw conflict("本轮创作讨论正在执行，请勿重复提交");
        return operation.result;
    }
    private void capacity(){if(operations.size()>=1024)throw conflict("创作讨论操作登记已满，暂不能接受新操作");}
    private static void validate(CreativeTurnRequest request){
        if(request==null || request.operationId()==null || request.operationId().isBlank()
                || request.operationId().length()>128 || request.sourceMessageIndex()==null || request.sourceMessageIndex()<0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"需要有效操作ID（最多128字符）及作者消息下标");
    }
    private static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
    private record Key(String work,String conversation,String id){}
    private record Source(String work,String conversation,int index){}
    private static final class Operation {
        final CreativeTurnRequest request;
        final FirstOutlineInput input;
        final OutlineReviewSnapshot basis;
        CreativeTurnResult result;
        RuntimeException failure;
        Operation(CreativeTurnRequest request,FirstOutlineInput input,OutlineReviewSnapshot basis){
            this.request=request;this.input=input;this.basis=basis;
        }
    }
}
