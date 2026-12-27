package com.shinianjava.agent.mcp;

import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.toolcalling.ToolCall;
import com.shinianjava.llm.toolcalling.ToolCallingModel;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.llm.toolcalling.ToolModelCompletion;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 端到端：真实 filesystem MCP server + ToolLoop。脚本化模型决定"查资料"，ToolLoop 真实执行
 * MCP 的 read_file，再把真实文件内容回填给模型产出最终回答。
 */
public final class McpToolLoopDemo {
    private McpToolLoopDemo() {}

    /** 脚本化模型：第一轮要求 read_file(设定资料)；第二轮把工具结果并入最终回答。 */
    static final class ScriptedModel implements ToolCallingModel {
        private final String file;
        int step = 0;

        ScriptedModel(String file) { this.file = file; }

        @Override public boolean supportsToolCalling() { return true; }

        @Override public String modelName() { return "scripted"; }

        @Override public ToolModelCompletion completeWithTools(String systemPrompt, List<ToolMessage> messages,
                List<ToolDefinition> tools, int maxOutputTokens, long timeoutMillis) {
            step++;
            if (step == 1) {
                var call = new ToolCall("call-1", "function", "read_file", "{\"path\":\"" + file.replace("\\", "\\\\") + "\"}");
                return new ToolModelCompletion(ToolMessage.assistant("", List.of(call)), "tool_calls");
            }
            String snippet = messages.stream().filter(m -> "tool".equals(m.role()))
                    .reduce((a, b) -> b).map(ToolMessage::content).orElse("（无工具结果）");
            if (snippet.length() > 160) snippet = snippet.substring(0, 160);
            return new ToolModelCompletion(ToolMessage.assistant("根据 MCP 读取的设定资料：\n" + snippet), "stop");
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = new File("evaluation/mcp-filesystem-demo").getAbsoluteFile();
        String file = new File(dir, "story-setting.md").getPath();
        var command = List.of("cmd", "/c", "npx", "-y", "@modelcontextprotocol/server-filesystem", dir.getPath());
        try (var client = new McpClient(new StdioMcpTransport(command))) {
            client.initialize();
            var executors = McpTools.toExecutors(client, client.listTools());
            var model = new ScriptedModel(file);
            var loop = new ToolLoop(model, new ToolLoop.Limits(4, 3, 2, 1024, 120_000, 8192), System::nanoTime);
            var task = new ToolLoop.Task("run-mfs", "w", "c", "根据设定资料，主角是谁？", "你是写作助手",
                    List.of(ToolMessage.user("根据设定资料，主角是谁？")), null, "demo", "p1", "t1",
                    Map.<String, Long>of());

            var result = loop.run(task, executors, () -> {});
            System.out.println("final_answer=\n" + result.text());
            long toolSteps = result.trace().steps().stream().filter(s -> "TOOL".equals(s.stage())).count();
            System.out.println("\ntool_steps=" + toolSteps);
        }
    }
}
