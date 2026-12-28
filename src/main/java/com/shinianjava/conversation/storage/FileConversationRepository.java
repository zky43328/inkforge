package com.shinianjava.conversation.storage;

import com.shinianjava.common.JsonFiles;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.writing.work.WorkService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 文件模式「持久化」会话仓储：把会话/消息落到 {@code data/conversations.json}，重启不丢。
 * 仅在 {@code storage.persistence=file} 时启用；默认（memory）仍用 {@link InMemoryConversationRepository}。
 */
@Service
@Profile("!mysql")
@ConditionalOnProperty(name = "storage.persistence", havingValue = "file")
public class FileConversationRepository implements ConversationRepository {

    static final class Data {
        public List<ConvItem> conversations = new ArrayList<>();
        public Map<String, List<MsgItem>> messages = new LinkedHashMap<>();
        public Set<String> deleted = new LinkedHashSet<>();
    }

    static final class ConvItem {
        public String id;
        public String workId;

        ConvItem() {}

        ConvItem(String id, String workId) {
            this.id = id;
            this.workId = workId;
        }
    }

    static final class MsgItem {
        public String role;
        public String content;

        MsgItem() {}

        MsgItem(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    private final WorkService workService;
    private final Path path;
    private final Data data;

    public FileConversationRepository(WorkService workService,
                                      @Value("${storage.conversations-file:data/conversations.json}") String file) {
        this.workService = workService;
        this.path = Path.of(file);
        Data loaded = JsonFiles.read(path, Data.class);
        this.data = loaded == null ? new Data() : loaded;
        if (data.conversations == null) data.conversations = new ArrayList<>();
        if (data.messages == null) data.messages = new LinkedHashMap<>();
        if (data.deleted == null) data.deleted = new LinkedHashSet<>();
    }

    private void persist() {
        JsonFiles.writeAtomic(path, data);
    }

    @Override
    public synchronized Conversation create(String workId) {
        if (workService.getById(workId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        String id = UUID.randomUUID().toString();
        data.conversations.add(new ConvItem(id, workId));
        persist();
        return new Conversation(id, workId);
    }

    @Override
    public synchronized List<Conversation> list(String workId) {
        if (workService.getById(workId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        return data.conversations.stream()
                .filter(c -> c.workId.equals(workId) && !data.deleted.contains(c.id))
                .sorted(Comparator.comparing(c -> c.id))
                .map(c -> new Conversation(c.id, c.workId)).toList();
    }

    @Override
    public synchronized Conversation find(String workId, String conversationId) {
        if (workService.getById(workId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        if (data.deleted.contains(conversationId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        }
        ConvItem conversation = data.conversations.stream()
                .filter(c -> c.id.equals(conversationId)).findFirst().orElse(null);
        if (conversation == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        }
        if (!workId.equals(conversation.workId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问该会话");
        }
        return new Conversation(conversation.id, conversation.workId);
    }

    @Override
    public synchronized void delete(String workId, String conversationId) {
        find(workId, conversationId);
        if (data.deleted.add(conversationId)) persist();
    }

    @Override
    public synchronized ChatMessage addUserMessage(String workId, String conversationId, String content) {
        find(workId, conversationId);
        if (content == null || content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息内容不能为空");
        }
        data.messages.computeIfAbsent(conversationId, key -> new ArrayList<>()).add(new MsgItem("user", content));
        persist();
        return new ChatMessage("user", content);
    }

    @Override
    public synchronized List<ChatMessage> messages(String workId, String conversationId) {
        find(workId, conversationId);
        return data.messages.getOrDefault(conversationId, List.of()).stream()
                .map(m -> new ChatMessage(m.role, m.content)).toList();
    }

    @Override
    public synchronized ChatMessage addAssistantMessage(String workId, String conversationId,
                                                        int expectedMessageCount, String content) {
        find(workId, conversationId);
        if (content == null || content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息内容不能为空");
        }
        int currentMessageCount = data.messages.getOrDefault(conversationId, List.of()).size();
        if (currentMessageCount != expectedMessageCount) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "会话已更新, 请重新生成回复");
        }
        data.messages.computeIfAbsent(conversationId, key -> new ArrayList<>())
                .add(new MsgItem("assistant", content));
        persist();
        return new ChatMessage("assistant", content);
    }

    @Override
    public synchronized <T> T guardMessages(String workId, String conversationId, List<ChatMessage> expectedMessages,
                                            Integer sourceMessageIndex, Supplier<T> commit) {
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
