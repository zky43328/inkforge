package com.shinianjava.llm.toolcalling;

/** Backend-owned tool definition. JSON text avoids exposing a mutable schema tree. */
public record ToolDefinition(String name, String description, String parametersJson) {
    public ToolDefinition {
        if (name == null || name.isBlank() || description == null || description.isBlank()
                || parametersJson == null || parametersJson.isBlank()) {
            throw new IllegalArgumentException("工具定义必须有名称、说明和参数schema");
        }
    }
}
