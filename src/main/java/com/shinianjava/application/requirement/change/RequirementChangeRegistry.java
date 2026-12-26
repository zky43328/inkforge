package com.shinianjava.application.requirement.change;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.WorkflowStore;

import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.function.Supplier;

/** Process-local questions. Caller holds requirement/conversation/outline guards before publication. */
@Component
public final class RequirementChangeRegistry {
    private final Map<String,Entry> questions=new HashMap<>();
    private WorkflowStore database;
    @Autowired(required=false)
    public void useDatabase(WorkflowStore database){this.database=database;}
    void save(Entry entry){if(database!=null)database.save(new WorkflowStore.RequirementState(
            entry.question,entry.expectedHistory,entry.basis,entry.closed,entry.confirmedInput,entry.confirmedSource,entry.confirmedDecision));}
    <T>T complete(Entry entry,java.util.function.Supplier<T> receipt){
        if(database==null)return receipt.get();
        return database.commit(entry.question.workId(),()->{save(entry);return receipt.get();});
    }
    private Entry restore(WorkflowStore.RequirementState state){
        if(state==null)return null;var entry=new Entry(state.question(),state.expectedHistory(),state.basis());
        entry.closed=state.closed();entry.confirmedInput=state.confirmedInput();entry.confirmedSource=state.confirmedSource();entry.confirmedDecision=state.confirmedDecision();return entry;
    }
    public synchronized Published publish(FirstOutlineInput input,String conversationId,
            OutlineReviewSnapshot basis,List<RequirementChange> changes,Supplier<ChatMessage> append){
        if(database==null && questions.size()>=1024)throw conflict("要求变更提问登记已满");
        var question=new RequirementChangeQuestion(UUID.randomUUID().toString(),input.work().id(),
                conversationId,input.requirements().version(),input.messages().size()-1,input.messages().size(),changes);
        var reply=append.get();
        var history=new ArrayList<>(input.messages());history.add(reply);
        var entry=new Entry(question,List.copyOf(history),basis);
        if(database==null)questions.put(question.id(),entry);else save(entry);
        return new Published(question,reply);
    }
    synchronized Entry find(String work,String conversation,String id){
        var entry=database==null?questions.get(id):restore(database.requirement(work,conversation,id));
        if(entry==null || !entry.question.workId().equals(work) || !entry.question.conversationId().equals(conversation))
            throw conflict("要求变更提问不存在或不属于当前作品会话");
        return entry;
    }
    public record Published(RequirementChangeQuestion question,ChatMessage reply){}
    /** Mutable fields are accessed only under RequirementChangeAnswerService.stateLock. */
    static final class Entry {
        final RequirementChangeQuestion question;
        final OutlineReviewSnapshot basis;
        List<ChatMessage> expectedHistory;
        boolean closed,inFlight;
        FirstOutlineInput confirmedInput;
        int confirmedSource=-1;
        RequirementAnswerDecision confirmedDecision;
        Entry(RequirementChangeQuestion question,List<ChatMessage> history,OutlineReviewSnapshot basis){
            this.question=question;this.expectedHistory=history;this.basis=basis;
        }
    }
    static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
