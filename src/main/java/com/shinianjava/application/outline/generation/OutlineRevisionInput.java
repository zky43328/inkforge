package com.shinianjava.application.outline.generation;

import com.shinianjava.agent.routing.outline.model.OutlineClarificationContext;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import java.util.List;

/** 修订任务的冻结输入，不从生成器中重新读取 latest。 */
public record OutlineRevisionInput(
        OutlineVersion outline, WorkRequirementSnapshot requirements,
        List<ChatMessage> messages, OutlineClarificationContext clarification,
        String revisionRequest,com.shinianjava.agent.context.ConversationMemory.Window memory) {
    public OutlineRevisionInput(OutlineVersion outline,WorkRequirementSnapshot requirements,List<ChatMessage> messages,OutlineClarificationContext clarification,String revisionRequest){this(outline,requirements,messages,clarification,revisionRequest,null);}

    public OutlineRevisionInput { messages = List.copyOf(messages); }
    public Object modelReference() {
        record Reference(OutlineVersion outline,WorkRequirementSnapshot requirements,Object memory,OutlineClarificationContext clarification,String revisionRequest){}
        return new Reference(outline,requirements,memory==null?com.shinianjava.agent.context.ConversationMemory.window(messages):memory,clarification,revisionRequest);
    }
}
