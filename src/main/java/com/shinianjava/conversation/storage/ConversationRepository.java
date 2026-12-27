package com.shinianjava.conversation.storage;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.model.Conversation;

import java.util.List;
import java.util.function.Supplier;

/**
 * 会话仓储契约。让 {@code WorkConversationService} 只依赖本接口，
 * 由 Spring 按 profile 注入内存实现（文件模式）或 MySQL 实现，去掉 {@code if(database!=null)} 双写。
 */
public interface ConversationRepository {

    Conversation create(String workId);

    List<Conversation> list(String workId);

    Conversation find(String workId, String conversationId);

    ChatMessage addUserMessage(String workId, String conversationId, String content);

    List<ChatMessage> messages(String workId, String conversationId);

    ChatMessage addAssistantMessage(String workId, String conversationId, int expectedMessageCount, String content);

    <T> T guardMessages(String workId, String conversationId, List<ChatMessage> expectedMessages,
                        Integer sourceMessageIndex, Supplier<T> commit);

    /** 软删除会话。 */
    void delete(String workId, String conversationId);
}
