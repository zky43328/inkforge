package com.shinianjava.application.discussion.creation;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.runtime.tool.ToolRunTrace;
import com.shinianjava.llm.ModelCallException.FailureCode;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.application.requirement.change.RequirementChangeQuestion;

public record CreativeTurnResult(CreativeTurnDecision decision, ChatMessage assistantMessage,
        OutlineVersion outline, RequirementChangeQuestion requirementQuestion, ToolRunTrace dialogueTrace, FailureCode decisionFailureCode) {
    public CreativeTurnResult(CreativeTurnDecision decision, ChatMessage assistantMessage,
            OutlineVersion outline, RequirementChangeQuestion requirementQuestion, ToolRunTrace dialogueTrace) {
        this(decision, assistantMessage, outline, requirementQuestion, dialogueTrace, null);
    }
    public CreativeTurnResult(CreativeTurnDecision decision, ChatMessage assistantMessage,
            OutlineVersion outline, RequirementChangeQuestion requirementQuestion) {
        this(decision, assistantMessage, outline, requirementQuestion, null);
    }
}
