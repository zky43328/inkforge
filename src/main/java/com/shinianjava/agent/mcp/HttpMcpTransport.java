package com.shinianjava.agent.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Streamable HTTP client for short, request-scoped tool sessions. */
public final class HttpMcpTransport implements McpTransport {
    private static final JsonMapper JSON = new JsonMapper();
    private static final int MAX_RESPONSE_BYTES = 131072;
    private static final Set<String> PROTOCOLS = Set.of("2025-03-26", "2025-06-18", "2025-11-25");
    private final URI endpoint;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    private String session;
    private String protocol;

    public HttpMcpTransport(URI endpoint) {
        this.endpoint = endpoint;
    }

    @Override public JsonNode request(long id, String method, Map<String, Object> params) {
        var response = exchange(id, method, params);
        if (response == null || response.has("error") || !response.hasNonNull("result"))
            throw new IllegalStateException("MCP 请求未返回有效结果");
        return response.get("result");
    }

    @Override public void notify(String method, Map<String, Object> params) {
        exchange(null, method, params);
    }

    @Override public void negotiatedProtocol(String version) {
        if (!PROTOCOLS.contains(version)) throw new IllegalStateException("不支持的 MCP HTTP 协议版本");
        protocol = version;
    }

    private JsonNode exchange(Long id, String method, Map<String, Object> params) {
        HttpURLConnection connection = null;
        try {
            connection = connect("POST", 2500);
            var message = new LinkedHashMap<String, Object>();
            message.put("jsonrpc", "2.0");
            if (id != null) message.put("id", id);
            message.put("method", method);
            message.put("params", params);
            var bytes = JSON.writeValueAsBytes(message);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setFixedLengthStreamingMode(bytes.length);
            try (var output = connection.getOutputStream()) { output.write(bytes); }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("MCP HTTP 状态 " + status);
            if (method.equals("initialize")) {
                session = connection.getHeaderField("Mcp-Session-Id");
                if (session != null && !session.matches("[\\x21-\\x7e]{1,256}"))
                    throw new IOException("无效的 MCP 会话标识");
            }
            if (id == null) return null;
            var type = connection.getContentType();
            if (type == null) throw new IOException("MCP 响应缺少 Content-Type");
            try (var input = new BufferedInputStream(connection.getInputStream())) {
                if (type.startsWith("text/event-stream")) return event(input, id);
                if (type.startsWith("application/json")) {
                    var response = JSON.readTree(read(input, false, new int[]{MAX_RESPONSE_BYTES}));
                    if (hasId(response, id)) return response;
                }
            }
            throw new IOException("MCP 响应无法和请求匹配");
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("MCP 通信未完成", failure);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private JsonNode event(InputStream input, long id) throws IOException {
        var remaining = new int[]{MAX_RESPONSE_BYTES};
        var data = new StringBuilder();
        String line;
        while ((line = read(input, true, remaining)) != null) {
            if (line.isEmpty() && !data.isEmpty()) {
                var response = JSON.readTree(data.toString());
                if (hasId(response, id)) return response;
                data.setLength(0);
            } else if (line.startsWith("data:")) {
                data.append(line.substring(5).stripLeading()).append('\n');
            }
        }
        throw new IOException("MCP 事件流未返回请求结果");
    }

    private static boolean hasId(JsonNode response, long id) {
        return response != null && response.path("id").isIntegralNumber()
                && response.path("id").asLong() == id;
    }

    private String read(InputStream input, boolean line, int[] remaining) throws IOException {
        var text = new ByteArrayOutputStream();
        while (true) {
            if (System.nanoTime() > deadline) throw new IOException("MCP 请求超时");
            int next = input.read();
            if (next == -1) return text.size() == 0 ? null : text.toString(StandardCharsets.UTF_8);
            if (--remaining[0] < 0) throw new IOException("MCP 响应超过大小限制");
            if (line && next == '\n') return text.toString(StandardCharsets.UTF_8).replaceFirst("\\r$", "");
            text.write(next);
        }
    }

    private HttpURLConnection connect(String method, int timeout) throws IOException {
        if (System.nanoTime() > deadline) throw new IOException("MCP 请求超时");
        var connection = (HttpURLConnection) endpoint.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(timeout);
        connection.setReadTimeout(timeout);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", "application/json, text/event-stream");
        if (session != null) connection.setRequestProperty("Mcp-Session-Id", session);
        if (protocol != null) connection.setRequestProperty("MCP-Protocol-Version", protocol);
        return connection;
    }

    @Override public void close() {
        if (session == null) return;
        HttpURLConnection connection = null;
        try {
            connection = connect("DELETE", 450);
            connection.getResponseCode();
        } catch (IOException ignored) {
            // Session expiry is owned by the service.
        } finally {
            session = null;
            if (connection != null) connection.disconnect();
        }
    }
}
