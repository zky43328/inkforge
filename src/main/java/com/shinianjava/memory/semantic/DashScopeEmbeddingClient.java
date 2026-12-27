package com.shinianjava.memory.semantic;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

/**
 * DashScope（阿里千问）OpenAI 兼容 embeddings 客户端，默认模型 text-embedding-v3。
 * DeepSeek 无 embedding 接口，故向量化走千问。密钥默认从环境变量 DASHSCOPE_API_KEY 读取。
 */
public final class DashScopeEmbeddingClient implements EmbeddingClient {
    public static final String DEFAULT_ENDPOINT =
            "https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings";
    public static final String DEFAULT_MODEL = "text-embedding-v3";

    private final String endpoint;
    private final String model;
    private final Duration timeout;
    private final Supplier<String> apiKey;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public DashScopeEmbeddingClient(long timeoutMillis, Supplier<String> apiKey) {
        this(DEFAULT_ENDPOINT, DEFAULT_MODEL, timeoutMillis, apiKey);
    }

    public DashScopeEmbeddingClient(String model, long timeoutMillis, Supplier<String> apiKey) {
        this(DEFAULT_ENDPOINT, model, timeoutMillis, apiKey);
    }

    public DashScopeEmbeddingClient(String endpoint, String model, long timeoutMillis, Supplier<String> apiKey) {
        this.endpoint = endpoint;
        this.model = model;
        this.timeout = Duration.ofMillis(timeoutMillis);
        this.apiKey = apiKey;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public double[] embed(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("待向量化文本为空");
        String key = apiKey.get();
        if (key == null || key.isBlank()) throw new IllegalStateException("未配置 DASHSCOPE_API_KEY");
        try {
            String body = json.writeValueAsString(Map.of(
                    "model", model, "input", text, "encoding_format", "float"));
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint)).timeout(timeout)
                    .header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("Embedding HTTP " + response.statusCode() + ": " + truncate(response.body()));
            }
            JsonNode data = json.readTree(response.body()).path("data");
            if (!data.isArray() || data.isEmpty()) throw new IllegalStateException("Embedding 响应缺少 data");
            JsonNode embedding = data.get(0).path("embedding");
            if (!embedding.isArray() || embedding.isEmpty()) throw new IllegalStateException("Embedding 向量为空");
            double[] vector = new double[embedding.size()];
            for (int i = 0; i < vector.length; i++) vector[i] = embedding.get(i).asDouble();
            return vector;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("embedding 被中断", interrupted);
        } catch (java.io.IOException io) {
            throw new IllegalStateException("embedding IO 失败", io);
        }
    }

    private static String truncate(String value) {
        if (value == null) return "";
        return value.length() > 200 ? value.substring(0, 200) : value;
    }
}
