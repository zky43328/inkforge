package com.shinianjava.application.outline.generation;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.application.requirement.change.ConfirmedRequirementChange;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Original snapshot for validation; modelReference is the bounded derived view. */
public record FirstOutlineInput(Work work, WorkRequirementSnapshot requirements,
                                List<ChatMessage> messages, ConfirmedRequirementChange confirmedRequirementChange,
                                com.shinianjava.agent.context.ConversationMemory.Window memory) {
    public FirstOutlineInput(Work work,WorkRequirementSnapshot requirements,List<ChatMessage> messages,ConfirmedRequirementChange change){this(work,requirements,messages,change,null);}
    public FirstOutlineInput withMemory(com.shinianjava.agent.context.ConversationMemory.Window window){return new FirstOutlineInput(work,requirements,messages,confirmedRequirementChange,window);}
    public com.shinianjava.agent.context.ConversationMemory.Window memory(){return memory==null?com.shinianjava.agent.context.ConversationMemory.window(messages):memory;}
    /** Model projection excludes the full archive; business guards still use messages(). */
    public Object modelReference(){
        record Reference(Work work,WorkRequirementSnapshot requirements,Object memory,ConfirmedRequirementChange confirmedRequirementChange,CurrentAuthorMessage currentAuthorMessage){}
        return new Reference(work,requirements,memory(),confirmedRequirementChange,currentAuthorMessage());
    }
    public List<ChatMessage> modelMessages(Object reference){
        String text=new tools.jackson.databind.ObjectMapper().writeValueAsString(reference);
        if(text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+messages.get(messages.size()-1).content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>262144)
            throw new IllegalArgumentException("首稿上下文超过预算");
        return List.of(new ChatMessage("user",text),messages.get(messages.size()-1));
    }

    public FirstOutlineInput { messages = List.copyOf(messages); }
    public FirstOutlineInput(Work work, WorkRequirementSnapshot requirements, List<ChatMessage> messages) {
        this(work, requirements, messages, null);
    }
    /** Derived from this same immutable history; never accept a model-supplied or newer source. */
    @JsonProperty("currentAuthorMessage")
    public CurrentAuthorMessage currentAuthorMessage() {
        int index=messages.size()-1;
        return index>=0 && "user".equals(messages.get(index).role())
                ? new CurrentAuthorMessage(index,messages.get(index).content()) : null;
    }
    public record CurrentAuthorMessage(int messageIndex,String content) {}
}
