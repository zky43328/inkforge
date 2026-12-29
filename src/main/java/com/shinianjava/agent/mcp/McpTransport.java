package com.shinianjava.agent.mcp;

import tools.jackson.databind.JsonNode;

import java.util.Map;

/**
 * MCP JSON-RPC 传输端口。request 阻塞直到拿到对应 id 的响应并返回其 result 节点；
 * notify 发送无响应的通知。真实实现走 stdio（{@link StdioMcpTransport}），测试用内存实现。
 */
public interface McpTransport extends AutoCloseable {
    JsonNode request(long id, String method, Map<String, Object> params);

    void notify(String method, Map<String, Object> params);

    default void negotiatedProtocol(String version) {}

    @Override
    void close();
}
