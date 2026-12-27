package com.shinianjava.agent.mcp;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 基于子进程 stdio 的 MCP 传输（换行分隔的 JSON-RPC 2.0）。用于连接真实 MCP server。 */
public final class StdioMcpTransport implements McpTransport {
    private record Response(Object id, JsonNode result, JsonNode error) {}

    private final Process process;
    private final BufferedWriter out;
    private final BufferedReader in;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public StdioMcpTransport(List<String> command) throws IOException {
        this.process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        this.out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        this.in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    }

    @Override
    public synchronized JsonNode request(long id, String method, Map<String, Object> params) {
        try {
            write(envelope(id, method, params));
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) continue;
                Response response = json.readValue(line, Response.class);
                if (response.id() instanceof Number number && number.longValue() == id) {
                    if (response.error() != null) throw new IllegalStateException("MCP error: " + response.error());
                    return response.result();
                }
            }
            throw new IllegalStateException("MCP 连接已关闭");
        } catch (IOException e) {
            throw new IllegalStateException("MCP stdio 通信失败", e);
        }
    }

    @Override
    public synchronized void notify(String method, Map<String, Object> params) {
        try {
            write(envelope(null, method, params));
        } catch (IOException e) {
            throw new IllegalStateException("MCP stdio 通知失败", e);
        }
    }

    private String envelope(Long id, String method, Map<String, Object> params) throws IOException {
        var env = new LinkedHashMap<String, Object>();
        env.put("jsonrpc", "2.0");
        if (id != null) env.put("id", id);
        env.put("method", method);
        env.put("params", params == null ? Map.of() : params);
        return json.writeValueAsString(env);
    }

    private void write(String line) throws IOException {
        out.write(line);
        out.write("\n");
        out.flush();
    }

    @Override
    public void close() {
        try {
            out.close();
            in.close();
        } catch (IOException ignored) {
            // ignore
        }
        process.destroy();
    }
}
