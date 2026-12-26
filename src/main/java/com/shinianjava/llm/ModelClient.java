package com.shinianjava.llm;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.toolcalling.ToolCallingModel;
import java.io.IOException;
import java.util.List;

/** Application-facing model port. Provider protocols and credentials stay behind this boundary. */
public interface ModelClient extends ToolCallingModel {
    int DEFAULT_MAX_OUTPUT_TOKENS = 1024;
    String modelName();
    long requestTimeoutMillis();
    String chat(List<ChatMessage> messages) throws IOException, InterruptedException;
    String chat(String systemPrompt, List<ChatMessage> messages) throws IOException, InterruptedException;
    ModelCompletion complete(String systemPrompt, List<ChatMessage> messages) throws IOException, InterruptedException;
    ModelCompletion complete(String systemPrompt, List<ChatMessage> messages, int maxOutputTokens)
            throws IOException, InterruptedException;
    ModelCompletion completeJson(String systemPrompt, List<ChatMessage> messages) throws IOException, InterruptedException;
    default ModelCompletion completeJson(String systemPrompt,List<ChatMessage> messages,int maxOutputTokens) throws IOException,InterruptedException {
        return complete(systemPrompt,messages,maxOutputTokens);
    }
}
