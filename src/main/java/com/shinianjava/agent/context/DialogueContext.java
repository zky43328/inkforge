package com.shinianjava.agent.context;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;

import java.util.List;

public record DialogueContext(Work work, String conversationId, WorkRequirementSnapshot requirements,
                              OutlineReviewSnapshot outlines, List<ChatMessage> messages, ConversationMemory.Window memory) {
    public DialogueContext(Work work,String conversationId,WorkRequirementSnapshot requirements,OutlineReviewSnapshot outlines,List<ChatMessage> messages){this(work,conversationId,requirements,outlines,messages,null);}
    public ConversationMemory.Window memory(){return memory==null?ConversationMemory.window(messages):memory;}
    public DialogueContext {
        messages = List.copyOf(messages);
        if (!work.id().equals(requirements.workId()) || !work.id().equals(outlines.workId())
                || messages.isEmpty() || !"user".equals(messages.get(messages.size() - 1).role())) {
            throw new IllegalArgumentException("讨论上下文必须绑定同一作品和当前作者消息");
        }
    }
}
