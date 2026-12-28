package com.shinianjava.conversation.storage;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.writing.work.WorkService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 文件模式（无数据库）下的会话仓储：内存实现，支持会话软删除（deleted 集合标记，find/list 过滤）。
 * MySQL profile 下不注册，改由 {@link MySqlConversationStore} 提供实现。
 */
@Service
@Profile("!mysql")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "storage.persistence", havingValue = "memory", matchIfMissing = true)
public class InMemoryConversationRepository implements ConversationRepository {

    private final WorkService workService;
    private final Map<String, Conversation> conversations = new HashMap<>();
    private final Map<String, List<ChatMessage>> messagesByConversation = new HashMap<>();
    private final Set<String> deleted = new HashSet<>();

    public InMemoryConversationRepository(WorkService workService) {
        this.workService = workService;
    }

    @Override
    public synchronized Conversation create(String workId) {
        if (workService.getById(workId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        String id = UUID.randomUUID().toString();
        Conversation conversation = new Conversation(id, workId);
        conversations.put(id, conversation);
        return conversation;
    }

    @Override
    public synchronized List<Conversation> list(String workId) {
        if (workService.getById(workId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        return conversations.values().stream()
                .filter(value -> value.workId().equals(workId) && !deleted.contains(value.id()))
                .sorted(Comparator.comparing(Conversation::id)).toList();
    }

    @Override
    public synchronized Conversation find(String workId, String conversationId) {
        if (workService.getById(workId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        if (deleted.contains(conversationId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        }
        Conversation conversation = conversations.get(conversationId);
        if (conversation == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        }
        if (!workId.equals(conversation.workId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问该会话");
        }
        return conversation;
    }

    @Override
    public synchronized void delete(String workId, String conversationId) {
        find(workId, conversationId); // 校验存在与归属（已删/不存在 → 404）
        deleted.add(conversationId);
    }

    @Override
    public synchronized ChatMessage addUserMessage(String workId, String conversationId, String content) {
        find(workId, conversationId);
        if (content == null || content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息内容不能为空");
        }
        ChatMessage message = new ChatMessage("user", content);
        messagesByConversation.computeIfAbsent(conversationId, key -> new ArrayList<>()).add(message);
        return message;
    }

    @Override
    public synchronized List<ChatMessage> messages(String workId, String conversationId) {
        find(workId, conversationId);
        return List.copyOf(messagesByConversation.getOrDefault(conversationId, List.of()));
    }

    @Override
    public synchronized ChatMessage addAssistantMessage(String workId, String conversationId,
                                                        int expectedMessageCount, String content) {
        find(workId, conversationId);
        if (content == null || content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息内容不能为空");
        }
        int currentMessageCount = messagesByConversation.getOrDefault(conversationId, List.of()).size();
        if (currentMessageCount != expectedMessageCount) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "会话已更新, 请重新生成回复");
        }
        ChatMessage message = new ChatMessage("assistant", content);
        messagesByConversation.computeIfAbsent(conversationId, key -> new ArrayList<>()).add(message);
        return message;
    }

    @Override
    public <T> T guardMessages(String workId, String conversationId, List<ChatMessage> expectedMessages,
                               Integer sourceMessageIndex, Supplier<T> commit) {
        synchronized (this) {
            List<ChatMessage> actual = messages(workId, conversationId);
            if (!actual.equals(expectedMessages)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        sourceMessageIndex == null
                                ? "会话依据已变化，请重新查看后再操作"
                                : "会话审阅依据已变化，请重新查看后再审阅");
            }
            if (sourceMessageIndex != null && (sourceMessageIndex < 0 || sourceMessageIndex >= actual.size()
                    || !"user".equals(actual.get(sourceMessageIndex).role()))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "审阅来源必须是当前会话中有效的作者消息");
            }
            return commit.get();
        }
    }
}
