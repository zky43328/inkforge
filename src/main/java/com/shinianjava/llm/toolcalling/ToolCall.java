package com.shinianjava.llm.toolcalling;

/** A protocol request, not an executed Java method. Arguments stay verbatim until tool validation. */
public record ToolCall(String id, String type, String name, String arguments) {
    public ToolCall {
        if (id == null || id.isBlank() || !"function".equals(type)
                || name == null || name.isBlank() || arguments == null) {
            throw new IllegalArgumentException("工具调用必须有有效ID、function类型、名称和参数字符串");
        }
    }
}
