package com.shinianjava.conversation.service;

import org.springframework.beans.factory.annotation.Autowired;

import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.storage.ConversationRepository;
import com.shinianjava.conversation.storage.InMemoryConversationRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Supplier;

@Service
public class WorkConversationService {
    // 存哪由 Spring 按 profile 注入：文件模式为 InMemoryConversationRepository，MySQL profile 为 MySqlConversationStore。
    private final ConversationRepository repository;

    @Autowired
    public WorkConversationService(ConversationRepository repository) {
        this.repository = repository;
    }

    /** 测试/旧调用的单参构造：使用内存仓储，与旧的“文件模式”行为完全一致。 */
    public WorkConversationService(WorkService workService) {
        this(new InMemoryConversationRepository(workService));
    }

    private com.shinianjava.application.memory.ConversationMemoryService memory;
    @Autowired(required=false)
    public void useMemory(com.shinianjava.application.memory.ConversationMemoryService memory){this.memory=memory;}

    public com.shinianjava.agent.context.ConversationMemory.Window prepareMemory(String work,String conversation,List<ChatMessage> originals) {
        getForWork(work,conversation);
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("摘要准备不能在数据库事务内执行");
        return memory==null?com.shinianjava.agent.context.ConversationMemory.window(originals):
            memory.prepare(work,conversation,originals,commit->commitIfMessagesUnchanged(work,conversation,originals,commit));
    }

    public Conversation create(String workId) {
        return repository.create(workId);
    }

    public List<Conversation> listForWork(String workId) {
        return repository.list(workId);
    }

    public Conversation getForWork(String workId, String conversationId) {
        return repository.find(workId, conversationId);
    }

    public void delete(String workId, String conversationId) {
        repository.delete(workId, conversationId);
    }

    public ChatMessage addUserMessage(String workId, String conversationId, String content) {
        return repository.addUserMessage(workId, conversationId, content);
    }

    public List<ChatMessage> getMessages(String workId, String conversationId) {
        return repository.messages(workId, conversationId);
    }

    /**
     * 在同一把消息锁内核对来源并完成短提交，避免检查通过后又收到新消息。
     * 回调仅用于状态提交，不能调用模型；外层有要求锁时，锁序必须是要求 → 会话 → 写作快照。
     */
    public <T> T commitIfMessagesUnchanged(
            String workId, String conversationId, List<ChatMessage> expectedMessages,
            int sourceMessageIndex, Supplier<T> commit) {
        return repository.guardMessages(workId, conversationId, expectedMessages, sourceMessageIndex, commit);
    }

    /** Explicit UI choices need a message guard but must not invent an author message. */
    public <T> T commitIfMessagesUnchanged(String workId, String conversationId,
            List<ChatMessage> expectedMessages, Supplier<T> commit) {
        return repository.guardMessages(workId, conversationId, expectedMessages, null, commit);
    }

    public ChatMessage addAssistantMessage(
            String workId,
            String conversationId,
            int expectedMessageCount,
            String content) {
        return repository.addAssistantMessage(workId, conversationId, expectedMessageCount, content);
    }
}
