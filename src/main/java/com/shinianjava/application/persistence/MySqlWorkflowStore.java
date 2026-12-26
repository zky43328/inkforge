package com.shinianjava.application.persistence;

import com.shinianjava.conversation.clarification.OutlineClarification;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.ObjectMapper;

/** Typed, bounded workflow snapshots. Content versions/messages remain in their own relational tables. */
@Service @Profile("mysql")
public class MySqlWorkflowStore implements WorkflowStore {
    private final WorkflowMapper mapper;private final MySqlCommitBoundary boundary;private final MySqlOperationJournal operations;
    private final ObjectMapper json=new ObjectMapper();
    public MySqlWorkflowStore(WorkflowMapper mapper,MySqlCommitBoundary boundary,MySqlOperationJournal operations){this.mapper=mapper;this.boundary=boundary;this.operations=operations;}
    public void save(RequirementState state){var q=state.question();boundary.inWork(q.workId(),()->{
        var input=state.confirmedInput();String status=state.closed()?(input==null?"DECLINED":"COMPLETED"):(input==null?"WAITING":"CONFIRMED");
        var row=new WorkflowMapper.RequirementRow(q.workId(),q.conversationId(),q.id(),q.requirementVersion(),q.sourceMessageIndex(),q.questionMessageIndex(),state.closed(),status,state.expectedHistory().size(),state.basis().target()==null?null:state.basis().target().version(),input==null?null:input.requirements().version(),input==null?null:state.confirmedSource(),json.writeValueAsString(state));
        mapper.requirement(row);
        if(state.closed())mapper.clearRequirementPointer(row);else mapper.requirementPointer(row,input==null?q.id():null,input==null?null:q.id());
        operations.effect();return null;
    });}
    public RequirementState requirement(String work,String conversation,String id){return decode(mapper.requirementState(work,conversation,id),RequirementState.class);}
    public List<RequirementState> openRequirements(String work,String conversation){return mapper.openRequirements(work,conversation).stream().map(s->decode(s,RequirementState.class)).toList();}
    public void save(ClarificationState state){var q=state.value();boundary.inWork(q.workId(),()->{
        var row=new WorkflowMapper.ClarificationRow(q.workId(),q.conversationId(),q.id(),q.targetOutlineVersion(),q.status().name(),state.requirementVersion(),state.messages().size(),q.sourceMessageIndex(),q.originalMessageIndex(),q.answerMessageIndex(),json.writeValueAsString(state));
        mapper.clarification(row);if(q.status()==OutlineClarification.Status.WAITING)mapper.clarificationPointer(row);else mapper.clearClarificationPointer(row);
        operations.effect();return null;
    });}
    public ClarificationState clarification(String work,String conversation,String id){return decode(mapper.clarificationState(work,conversation,id),ClarificationState.class);}
    public List<ClarificationState> waitingClarifications(String work,String conversation){return mapper.waitingClarifications(work,conversation).stream().map(s->decode(s,ClarificationState.class)).toList();}
    public DialogueState dialogue(String work,String conversation){return decode(mapper.workflowState(work,conversation),DialogueState.class);}
    public <T>T commit(String work,java.util.function.Supplier<T> action){return boundary.inWork(work,action);}
    public void save(String work,String conversation,DialogueState state){boundary.inWork(work,()->{mapper.workflow(work,conversation,json.writeValueAsString(state),state.requirementQuestionId(),state.clarificationId(),state.continuation()==null?null:state.continuation().questionId());return null;});}
    private <T>T decode(String value,Class<T> type){return value==null?null:json.readValue(value,type);}
}
