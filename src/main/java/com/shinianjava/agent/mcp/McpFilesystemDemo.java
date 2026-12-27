package com.shinianjava.agent.mcp;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 写作查资料演示：通过 stdio 启动官方 @modelcontextprotocol/server-filesystem，
 * 限定到一个资料目录，列出目录并用 read_file 读取"故事设定资料"，模拟 Agent 查资料。
 */
public final class McpFilesystemDemo {
    private McpFilesystemDemo() {}

    public static void main(String[] args) throws Exception {
        File dir = new File("evaluation/mcp-filesystem-demo").getAbsoluteFile();
        List<String> command = List.of("cmd", "/c", "npx", "-y",
                "@modelcontextprotocol/server-filesystem", dir.getPath());
        try (var client = new McpClient(new StdioMcpTransport(command))) {
            client.initialize();
            var tools = client.listTools();
            System.out.println("tool_count=" + tools.size());
            System.out.println("tools=" + tools.stream().map(McpTool::name).toList());

            String file = new File(dir, "story-setting.md").getPath();
            McpCallResult result = client.callTool("read_file", Map.of("path", file));
            String text = result.text();
            System.out.println("call read_file(story-setting.md) -> error=" + result.error() + " len=" + text.length());
            System.out.println("----- 文件内容前段 -----");
            System.out.println(text.length() > 400 ? text.substring(0, 400) : text);
        }
    }
}
