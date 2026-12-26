package com.shinianjava.llm.toolcalling;

import java.util.HashSet;
import java.util.List;

/** Run-local messages; these do not change the stored conversation message format. */
public record ToolMessage(String role, String content, List<ToolCall> toolCalls, String toolCallId) {
    public ToolMessage {
        toolCalls = List.copyOf(toolCalls);
        if ("assistant".equals(role)) {
            if (toolCallId != null || (toolCalls.isEmpty() && (content == null || content.isBlank()))) {
                throw new IllegalArgumentException("assistant消息需要文本或工具调用，不能带tool_call_id");
            }
            var ids = new HashSet<String>();
            for (var call : toolCalls) {
                if (!ids.add(call.id())) throw new IllegalArgumentException("同条消息工具调用ID不能重复");
            }
        } else if ("user".equals(role) || "tool".equals(role)) {
            if (content == null || content.isBlank() || !toolCalls.isEmpty()
                    || ("user".equals(role) && toolCallId != null)
                    || ("tool".equals(role) && (toolCallId == null || toolCallId.isBlank()))) {
                throw new IllegalArgumentException("user或tool消息内容及调用关联无效");
            }
        } else {
            throw new IllegalArgumentException("运行内消息只允许user、assistant或tool角色");
        }
    }

    public static ToolMessage user(String content) {
        return new ToolMessage("user", content, List.of(), null);
    }

    public static ToolMessage assistant(String content) {
        return assistant(content, List.of());
    }

    public static ToolMessage assistant(String content, List<ToolCall> calls) {
        return new ToolMessage("assistant", content, calls, null);
    }

    public static ToolMessage tool(String callId, String content) {
        return new ToolMessage("tool", content, List.of(), callId);
    }
}
