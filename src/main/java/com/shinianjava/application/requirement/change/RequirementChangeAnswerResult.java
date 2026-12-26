package com.shinianjava.application.requirement.change;

import com.shinianjava.application.discussion.creation.CreativeTurnResult;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;

/** A successful requirement checkpoint can survive a failed continuation. Inspect outcome, not only HTTP200. */
public record RequirementChangeAnswerResult(Outcome outcome,RequirementChangeQuestion question,
        RequirementAnswerDecision decision,WorkRequirementSnapshot confirmedRequirements,
        ChatMessage assistantMessage,CreativeTurnResult nextTurn,ContinuationError continuationError){
    public enum Outcome{CONFIRMED,DECLINED,CLARIFY,CONFIRMED_CONTINUATION_FAILED}
    public record ContinuationError(int status,String code,String message,
                                    String stage,String causeCode,String detail){}
}
