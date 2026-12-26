package com.shinianjava.application.discussion;

import com.shinianjava.agent.routing.outline.model.OutlineClarificationContext;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import java.util.List;

/** 本次审阅冻结的生成依据；messages 是最近六条历史和本次作者消息。 */
public record OutlineDiscussionInput(
        OutlineVersion outline,
        WorkRequirementSnapshot requirements,
        List<ChatMessage> messages,
        OutlineClarificationContext clarification,
        OutlineAdoptionDecision responseBoundary,
        OutlineUnderstanding understanding,
        String revisedOutlineContent,com.shinianjava.agent.context.ConversationMemory.Window memory) {
    public OutlineDiscussionInput(OutlineVersion outline,WorkRequirementSnapshot requirements,List<ChatMessage> messages,OutlineClarificationContext clarification,OutlineAdoptionDecision boundary,OutlineUnderstanding understanding,String revised){this(outline,requirements,messages,clarification,boundary,understanding,revised,null);}

    public OutlineDiscussionInput(OutlineVersion outline, WorkRequirementSnapshot requirements,
                                  List<ChatMessage> messages, OutlineClarificationContext clarification,
                                  OutlineAdoptionDecision responseBoundary, OutlineUnderstanding understanding) {
        this(outline, requirements, messages, clarification, responseBoundary, understanding, null);
    }
    public OutlineDiscussionInput(OutlineVersion outline, WorkRequirementSnapshot requirements,
                                  List<ChatMessage> messages, OutlineClarificationContext clarification) {
        this(outline, requirements, messages, clarification, null, null);
    }
    public OutlineDiscussionInput {
        messages = List.copyOf(messages);
    }
    public Object modelReference() {
        record Reference(OutlineVersion outline,WorkRequirementSnapshot requirements,Object memory,OutlineClarificationContext clarification,OutlineAdoptionDecision responseBoundary,OutlineUnderstanding understanding,String revisedOutlineContent){}
        return new Reference(outline,requirements,memory==null?com.shinianjava.agent.context.ConversationMemory.window(messages):memory,clarification,responseBoundary,understanding,revisedOutlineContent);
    }
}
