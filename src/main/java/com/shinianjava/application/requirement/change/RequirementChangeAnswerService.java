package com.shinianjava.application.requirement.change;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.OperationJournal;

import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.llm.ModelCallException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static com.shinianjava.application.requirement.change.RequirementChangeRegistry.conflict;
import static com.shinianjava.application.requirement.change.RequirementChangeAnswerResult.Outcome.*;

/** Confirmation is one checkpoint; downstream discussion/generation is a separate, explicitly reported step. */
@Service
public class RequirementChangeAnswerService {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(RequirementChangeAnswerService.class);
    private final WorkService works;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final OutlineVersionService versions;
    private final RequirementChangeRegistry questions;
    private final RequirementAnswerInterpreter interpreter;
    private final CreativeTurnService creative;
    private final Object stateLock=new Object();
    private final Map<Key,Operation> operations=new HashMap<>();
    private final Map<Source,Operation> bySource=new HashMap<>();
    private OperationJournal journal;
    @Autowired(required=false)
    public void useOperationJournal(OperationJournal journal){this.journal=journal;}


    public RequirementChangeAnswerService(WorkService works,WorkConversationService conversations,
            WorkRequirementService requirements,OutlineVersionService versions,RequirementChangeRegistry questions,
            RequirementAnswerInterpreter interpreter,CreativeTurnService creative){
        this.works=works;this.conversations=conversations;this.requirements=requirements;this.versions=versions;
        this.questions=questions;this.interpreter=interpreter;this.creative=creative;
    }
    public RequirementChangeAnswerResult answer(String work,String conversation,RequirementChangeAnswerRequest request){

        if(journal==null)return answerInternal(work,conversation,request);
        conversations.getForWork(work,conversation);validate(request);
        try{return journal.execute("REQUIREMENT_ANSWER",work,conversation,request.operationId(),request,request.sourceMessageIndex(),RequirementChangeAnswerResult.class,
                value->value.continuationError()!=null,()->answerInternal(work,conversation,request));}
        finally{synchronized(stateLock){var op=operations.remove(new Key(work,conversation,request.operationId()));
            if(op!=null){operations.values().removeIf(value->value==op);bySource.values().removeIf(value->value==op);}}}

    }
    public RequirementChangeAnswerResult answerInternal(String work,String conversation,RequirementChangeAnswerRequest request){
        conversations.getForWork(work,conversation);validate(request);
        var key=new Key(work,conversation,request.operationId());
        var source=new Source(work,conversation,request.sourceMessageIndex());
        synchronized(stateLock){
            var previous=operations.get(key);
            if(previous!=null)return replay(previous,request);
            var same=bySource.get(source);
            if(same!=null)return alias(key,same,request);
            questions.find(work,conversation,request.questionId());
        }
        var snapshot=requirements.getSnapshot(work);
        var messages=conversations.getMessages(work,conversation);
        var input=new FirstOutlineInput(works.getById(work),snapshot,messages).withMemory(conversations.prepareMemory(work,conversation,messages));
        var operation=requirements.commitIfRequirementsUnchanged(work,snapshot.version(),
                ()->conversations.commitIfMessagesUnchanged(work,conversation,messages,request.sourceMessageIndex(),()->{
                    synchronized(stateLock){
                        var previous=operations.get(key);
                        if(previous!=null){replay(previous,request);return previous;}
                        var same=bySource.get(source);
                        if(same!=null){alias(key,same,request);return same;}
                        var entry=questions.find(work,conversation,request.questionId());
                        if(entry.inFlight)throw conflict("此提问的回答正在处理，请勿重复提交");
                        boolean resume=entry.confirmedInput!=null;
                        if(resume){
                            if(request.sourceMessageIndex()!=entry.confirmedSource
                                    || !entry.confirmedInput.work().equals(input.work())
                                    || !entry.confirmedInput.requirements().equals(input.requirements())
                                    || !entry.confirmedInput.messages().equals(input.messages()))
                                throw conflict("要求已确认，但后续依据已变化，不能按旧回答继续");
                        }else{
                            if(entry.closed || entry.question.requirementVersion()!=snapshot.version()
                                    || request.sourceMessageIndex()!=messages.size()-1
                                    || messages.size()!=entry.expectedHistory.size()+1
                                    || !messages.subList(0,entry.expectedHistory.size()).equals(entry.expectedHistory))
                                throw conflict("提问依据已变化或回答未紧接该提问，请重新讨论");
                        }
                        return versions.commitIfUnchanged(entry.basis,()->{
                            capacity();entry.inFlight=true;
                            var created=new Operation(request,input,entry);
                            operations.put(key,created);bySource.put(source,created);return created;
                        });
                    }
                }));
        synchronized(stateLock){if(operation.result!=null)return operation.result;}
        try{
            if(operation.entry.confirmedInput==null){
                var decision=interpreter.interpret(operation.entry.question,operation.input);
                requirements.commitIfRequirementsUnchanged(work,snapshot.version(),
                        ()->conversations.commitIfMessagesUnchanged(work,conversation,messages,request.sourceMessageIndex(),()->{
                            synchronized(stateLock){
                                return versions.commitIfUnchanged(operation.entry.basis,()->{
                                    var entry=operation.entry;
                                    if(decision.action()==RequirementAnswerDecision.Action.CONFIRM){
                                        var saved=requirements.confirmReplacements(work,snapshot.version(),
                                                entry.question.changes(),conversation,request.sourceMessageIndex(),
                                                entry.question.sourceMessageIndex());
                                        var committed=new ConfirmedRequirementChange(entry.question.id(),conversation,
                                                request.sourceMessageIndex(),snapshot.version(),saved.version(),
                                                entry.question.changes());
                                        entry.confirmedInput=new FirstOutlineInput(operation.input.work(),saved,messages,committed).withMemory(operation.input.memory());
                                        entry.confirmedSource=request.sourceMessageIndex();
                                        entry.confirmedDecision=decision;questions.save(entry);
                                    }else{
                                        String reply=decision.reply();
                                        if(decision.action()==RequirementAnswerDecision.Action.CLARIFY)
                                            reply+="\n仍待确认的整组变更：\n"+entry.question.changes().stream()
                                                    .map(c->c.key()+": "+c.oldValue()+" → "+c.newValue())
                                                    .collect(java.util.stream.Collectors.joining("\n"));
                                        var assistant=conversations.addAssistantMessage(work,conversation,messages.size(),reply);
                                        entry.expectedHistory=conversations.getMessages(work,conversation);
                                        entry.closed=decision.action()==RequirementAnswerDecision.Action.DECLINE;
                                        operation.result=new RequirementChangeAnswerResult(entry.closed?DECLINED:CLARIFY,
                                                entry.question,decision,null,assistant,null,null);
                                        entry.inFlight=false;questions.save(entry);
                                        if(journal!=null)journal.checkpoint(operation.result);
                                    }
                                    return null;
                                });
                            }
                        }));
            }
            synchronized(stateLock){if(operation.result!=null)return operation.result;}
            return continueAfterConfirmation(conversation,key,source,operation);
        }catch(RuntimeException failure){
            synchronized(stateLock){
                operation.failure=failure;operation.entry.inFlight=false;bySource.remove(source,operation);
            }
            throw failure;
        }
    }
    private RequirementChangeAnswerResult continueAfterConfirmation(String conversation,Key key,
            Source source,Operation operation){
        var entry=operation.entry;
        try{
            // The saved requirement snapshot and exact author answer travel through both downstream model calls.
            var next=creative.advanceFromSnapshot(conversation,new CreativeTurnRequest(
                    "confirmed:"+UUID.nameUUIDFromBytes((key.id()+":"+entry.question.id())
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)),operation.request.sourceMessageIndex()),
                    entry.confirmedInput,entry.basis);
            synchronized(stateLock){
                operation.result=new RequirementChangeAnswerResult(CONFIRMED,entry.question,entry.confirmedDecision,
                        entry.confirmedInput.requirements(),null,next,null);
                entry.closed=true;entry.inFlight=false;
                return questions.complete(entry,()->journal==null?operation.result:journal.checkpoint(operation.result));
            }
        }catch(RuntimeException failure){
            int status=failure instanceof ResponseStatusException ex?ex.getStatusCode().value()
                    :failure instanceof ModelCallException?502:500;
            String code=status==409?"BASIS_CHANGED":status==502?"MODEL_CALL_FAILED":"CONTINUATION_FAILED";
            var modelFailure=failure instanceof ModelCallException ex?ex:null;
            String stage=modelFailure==null?"CONTINUATION":modelFailure.stage().name();
            String causeCode=modelFailure==null?code:modelFailure.failureCode().name();
            String detail=modelFailure==null?(status==409?"保存确认后，要求、会话或大纲依据已变化":"后续执行或保存失败；具体运行时异常未向接口公开")
                    :modelFailure.failureCode().description();
            log.warn("要求已确认但后续失败 questionId={} stage={} causeCode={} status={}",
                    entry.question.id(),stage,causeCode,status);
            // Requirements have already changed. Do not roll back or report this as an all-or-nothing failure.
            var error=new RequirementChangeAnswerResult.ContinuationError(status,code,
                    "新要求已保存，后续步骤未完成。依据未变化时可用新的operationId重试；原ID仅回放本次结果。",
                    stage,causeCode,detail);
            synchronized(stateLock){
                operation.result=new RequirementChangeAnswerResult(CONFIRMED_CONTINUATION_FAILED,entry.question,
                        entry.confirmedDecision,entry.confirmedInput.requirements(),null,null,error);
                entry.inFlight=false;bySource.remove(source,operation);
                return questions.complete(entry,()->journal==null?operation.result:journal.checkpoint(operation.result,true));
            }
        }
    }
    private RequirementChangeAnswerResult alias(Key key,Operation operation,RequirementChangeAnswerRequest request){
        var result=replay(operation,request);capacity();operations.put(key,operation);return result;
    }
    private RequirementChangeAnswerResult replay(Operation operation,RequirementChangeAnswerRequest request){
        if(!operation.request.questionId().equals(request.questionId())
                || !operation.request.sourceMessageIndex().equals(request.sourceMessageIndex()))
            throw conflict("操作ID或回答来源已绑定其他提问，不能更换内容");
        if(operation.failure!=null)throw operation.failure;
        if(operation.result==null)throw conflict("要求确认仍在处理，请勿重复提交");
        return operation.result;
    }
    private void capacity(){if(operations.size()>=1024)throw conflict("要求确认操作登记已满");}
    private static void validate(RequirementChangeAnswerRequest request){
        if(request==null || request.operationId()==null || request.operationId().isBlank()
                || request.operationId().length()>128 || request.questionId()==null || request.questionId().isBlank()
                || request.questionId().length()>128 || request.sourceMessageIndex()==null || request.sourceMessageIndex()<0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"需要有效operationId、questionId及作者消息下标");
    }
    private record Key(String work,String conversation,String id){}
    private record Source(String work,String conversation,int index){}
    private static final class Operation{
        final RequirementChangeAnswerRequest request;
        final FirstOutlineInput input;
        final RequirementChangeRegistry.Entry entry;
        RequirementChangeAnswerResult result;
        RuntimeException failure;
        Operation(RequirementChangeAnswerRequest request,FirstOutlineInput input,RequirementChangeRegistry.Entry entry){
            this.request=request;this.input=input;this.entry=entry;
        }
    }
}
