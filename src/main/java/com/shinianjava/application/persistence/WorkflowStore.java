package com.shinianjava.application.persistence;

import com.shinianjava.application.requirement.change.*;
import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.conversation.clarification.OutlineClarification;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;

import java.util.List;
import java.util.function.Supplier;

/** Durable progress of requirement confirmations, outline clarifications and Studio turns. */
public interface WorkflowStore {
    record RequirementState(RequirementChangeQuestion question,List<ChatMessage> expectedHistory,OutlineReviewSnapshot basis,
            boolean closed,FirstOutlineInput confirmedInput,int confirmedSource,RequirementAnswerDecision confirmedDecision){}
    record ClarificationState(OutlineClarification value,List<ChatMessage> messages,long requirementVersion,OutlineReviewSnapshot basis){}
    record DialogueState(String requirementQuestionId,String clarificationId,RequirementChangeAnswerRequest continuation){}

    void save(RequirementState state);
    RequirementState requirement(String work, String conversation, String id);
    List<RequirementState> openRequirements(String work, String conversation);
    void save(ClarificationState state);
    ClarificationState clarification(String work, String conversation, String id);
    List<ClarificationState> waitingClarifications(String work, String conversation);
    DialogueState dialogue(String work, String conversation);
    <T> T commit(String work, Supplier<T> action);
    void save(String work, String conversation, DialogueState state);
}
