package com.shinianjava.agent.mcp;

/** 一个 MCP 工具（名称 + 描述 + 入参 schema 的 JSON 字符串）。 */
public record McpTool(String name, String description, String inputSchema, boolean readOnly) {
    public McpTool(String name, String description, String inputSchema) {
        this(name, description, inputSchema, false);
    }
}
