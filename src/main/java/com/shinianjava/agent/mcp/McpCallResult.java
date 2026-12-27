package com.shinianjava.agent.mcp;

/** 一次 MCP 工具调用的结果（文本内容 + 是否出错）。 */
public record McpCallResult(String text, boolean error) {}
