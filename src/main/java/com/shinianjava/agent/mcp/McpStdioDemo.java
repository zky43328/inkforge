package com.shinianjava.agent.mcp;

import java.io.File;
import java.util.List;
import java.util.Map;

/** 真实 stdio 往返演示：启动 McpDemoServer 子进程，用 StdioMcpTransport 连接并调用其工具。 */
public final class McpStdioDemo {
    private McpStdioDemo() {}

    public static void main(String[] args) throws Exception {
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        String classpath = System.getProperty("java.class.path");
        var command = List.of(java, "-cp", classpath, "com.shinianjava.agent.mcp.McpDemoServer");
        try (var client = new McpClient(new StdioMcpTransport(command))) {
            client.initialize();
            var tools = client.listTools();
            System.out.println("tools=" + tools.stream().map(McpTool::name).toList());
            McpCallResult result = client.callTool("word_count", Map.of("text", "拾念 InkForge"));
            System.out.println("call word_count -> text=" + result.text() + " error=" + result.error());
        }
    }
}
