package com.shinianjava.agent.routing.platform;

import com.shinianjava.conversation.model.ChatMessage;
import java.util.List;

/** Frozen facts only. No Skill instructions, full novel, tools or write permissions. */
public record PlatformSelectionInput(String workId, String conversationId, String question, List<Option> options,
        List<ChatMessage> messages, int sourceMessageIndex, int acceptedOutlineVersion,
        long requirementVersion, long selectionRevision, String currentProfileId,
        com.shinianjava.agent.context.ConversationMemory.Window memory) {
    public PlatformSelectionInput(String work,String conversation,String question,List<Option> options,List<ChatMessage> messages,int source,int outline,long requirement,long selection,String profile){this(work,conversation,question,options,messages,source,outline,requirement,selection,profile,null);}
    public PlatformSelectionInput withMemory(com.shinianjava.agent.context.ConversationMemory.Window window){return new PlatformSelectionInput(workId,conversationId,question,options,messages,sourceMessageIndex,acceptedOutlineVersion,requirementVersion,selectionRevision,currentProfileId,window);}
    public Object modelReference(){
        record Reference(String workId,String conversationId,String question,List<Option> options,Object memory,int sourceMessageIndex,int acceptedOutlineVersion,long requirementVersion,long selectionRevision,String currentProfileId){}
        return new Reference(workId,conversationId,question,options,memory==null?com.shinianjava.agent.context.ConversationMemory.window(messages):memory,sourceMessageIndex,acceptedOutlineVersion,requirementVersion,selectionRevision,currentProfileId);
    }

    public static final String QUESTION = "首批支持知乎盐选，请选择通用、女频或男频，也可以直接告诉我";
    public record Option(String profileId, String label, String description) {}
    public PlatformSelectionInput {
        options = List.copyOf(options);
        messages = List.copyOf(messages);
    }
}
