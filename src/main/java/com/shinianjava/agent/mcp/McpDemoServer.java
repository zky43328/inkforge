package com.shinianjava.agent.mcp;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一个最小 MCP server（stdio，换行分隔 JSON-RPC 2.0），仅用于联调演示：提供 word_count 工具。 */
public final class McpDemoServer {
    private record Request(Object id, String method, JsonNode params) {}
    private record Call(String name, JsonNode arguments) {}
    private record WordArgs(String text) {}

    private McpDemoServer() {}

    public static void main(String[] args) throws Exception {
        var json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var out = new BufferedWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) continue;
            Request request = json.readValue(line, Request.class);
            if (request.method() == null || request.id() == null) continue; // 通知无需响应
            Object result = switch (request.method()) {
                case "initialize" -> Map.of("protocolVersion", "2024-11-05",
                        "serverInfo", Map.of("name", "inkforge-demo"), "capabilities", Map.of());
                case "tools/list" -> Map.of("tools", List.of(Map.of(
                        "name", "word_count", "description", "统计文本字符数",
                        "inputSchema", Map.of("type", "object"))));
                case "tools/call" -> {
                    Call call = json.readValue(request.params().toString(), Call.class);
                    if (!"word_count".equals(call.name())) {
                        yield Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "unsupported tool")));
                    }
                    WordArgs wordArgs = json.readValue(call.arguments().toString(), WordArgs.class);
                    int count = wordArgs.text() == null ? 0 : wordArgs.text().length();
                    yield Map.of("content", List.of(Map.of("type", "text", "text", count + "字")));
                }
                default -> null;
            };
            var response = new LinkedHashMap<String, Object>();
            response.put("jsonrpc", "2.0");
            response.put("id", request.id());
            response.put("result", result);
            out.write(json.writeValueAsString(response));
            out.write("\n");
            out.flush();
        }
    }
}
