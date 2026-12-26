package com.shinianjava.conversation.legacy;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class LegacyConversationService {
    private final ModelClient modelClient;

    private final Map<String, List<ChatMessage>> conversations =
            new HashMap<>();

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path historyFile = Path.of("data","conversations.json");

    public LegacyConversationService(ModelClient modelClient) throws IOException {
        this.modelClient = modelClient;
        loadConversations(); // 创建服务对象时自动加载会话历史
    }

    public synchronized String chat(String conversationId, String inspiration)
            throws IOException, InterruptedException {

        List<ChatMessage> history = conversations.computeIfAbsent(
                conversationId,
                key -> new ArrayList<>()
        );

        List<ChatMessage> messages = new ArrayList<>(history);
        messages.add(new ChatMessage("user", inspiration));

        String answer = modelClient.chat(messages);

        history.add(new ChatMessage("user", inspiration));
        history.add(new ChatMessage("assistant", answer));

        savaConversations();
        return answer;
    }

    public synchronized List<ChatMessage> getMessages(String conversationId) {
        List<ChatMessage> history = conversations.get(conversationId);

        if (history == null) {
            return List.of();
        }

        return List.copyOf(history);
    }

    // 保存会话历史
    private void savaConversations() throws IOException{
        Files.createDirectories(historyFile.getParent());

        String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(conversations);
        Files.writeString(historyFile, json);
    }

    // 启动时从文件中恢复历史
    private void loadConversations() throws  IOException{
        if(!Files.exists(historyFile)){
            return;
        }

        String json = Files.readString(historyFile);

        // json转成Java对象
        Map<String, List<ChatMessage>> saved =
                mapper.readValue(json, new TypeReference<Map<String, List<ChatMessage>>>(){});
        conversations.putAll(saved);
    }

    // 删除会话
    public synchronized boolean deleteConversation(String conversationId)
            throws IOException {

        List<ChatMessage> removed = conversations.remove(conversationId);

        if (removed == null) {
            return false;
        }

        savaConversations();
        return true;
    }
}
