package com.shinianjava.application.memory;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.conversation.ConversationDigest;
import java.util.List;
@FunctionalInterface
public interface ConversationDigestGenerator {
 ConversationDigest generate(String workId,String conversationId,List<ChatMessage> originals,int from,int through) throws Exception;
}
