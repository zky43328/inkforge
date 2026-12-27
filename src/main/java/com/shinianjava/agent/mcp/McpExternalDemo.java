package com.shinianjava.agent.mcp;

import java.util.List;
import java.util.Map;

/**
 * 真实外部 MCP server 联调：通过 stdio 启动官方 @modelcontextprotocol/server-everything，
 * 握手 → 列出其工具 → 调用 add 工具，验证"连接真实外部 MCP server 并调用工具"。
 */
public final class McpExternalDemo {
    private McpExternalDemo() {}

    public static void main(String[] args) throws Exception {
        // Windows 下 npx 是 .cmd，需经 cmd /c 启动；server-everything 提供 add/echo 等演示工具。
        List<String> command = List.of("cmd", "/c", "npx", "-y", "@modelcontextprotocol/server-everything");
        try (var client = new McpClient(new StdioMcpTransport(command))) {
            client.initialize();
            var tools = client.listTools();
            System.out.println("tool_count=" + tools.size());
            System.out.println("tools=" + tools.stream().map(McpTool::name).toList());
            McpCallResult result = client.callTool("echo", Map.of("message", "hello from inkforge"));
            System.out.println("call echo(...) -> text=" + result.text() + " error=" + result.error());
        }
    }
}
