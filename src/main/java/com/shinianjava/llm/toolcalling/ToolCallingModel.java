package com.shinianjava.llm.toolcalling;

import java.io.IOException;
import java.util.List;

/** Harness-facing port. The caller supplies remaining request time; no tool is executed here. */
public interface ToolCallingModel {
    default boolean supportsToolCalling() { return false; }

    default String modelName() { return null; }

    default String toolProtocol() { return null; }

    ToolModelCompletion completeWithTools(String systemPrompt, List<ToolMessage> messages,
            List<ToolDefinition> tools, int maxOutputTokens, long timeoutMillis)
            throws IOException, InterruptedException;
}
