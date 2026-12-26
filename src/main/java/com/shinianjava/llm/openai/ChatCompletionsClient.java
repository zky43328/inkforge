package com.shinianjava.llm.openai;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.llm.*;
import com.shinianjava.llm.config.ModelProfile;
import java.util.function.Supplier;

import com.shinianjava.conversation.model.ChatMessage;

import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.llm.toolcalling.ToolModelCompletion;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;

public class ChatCompletionsClient implements ModelClient {
    private static final Logger log = LoggerFactory.getLogger(ChatCompletionsClient.class);
    @Override public boolean supportsToolCalling() { return profile.toolCalling(); }
    @Override public String toolProtocol() { return "chat-completions-tools-v1"; }
    public static final int MAX_OUTPUT_TOKENS = ModelClient.DEFAULT_MAX_OUTPUT_TOKENS;
    private static final ObjectMapper COMPLETION_MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final String model;
    private final long requestTimeoutMillis;
    private final ModelProfile profile;
    private final Supplier<String> credentials;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();


    public ChatCompletionsClient(ModelProfile profile, Supplier<String> credentials) {
        this.profile = java.util.Objects.requireNonNull(profile);
        this.credentials = java.util.Objects.requireNonNull(credentials);
        this.model = profile.model();
        this.requestTimeoutMillis = profile.requestTimeoutMillis();
    }

    public String modelName() { return model; }
    public long requestTimeoutMillis() { return requestTimeoutMillis; }

    /** A model turn only; the Harness is responsible for executing any requested tools. */
    @Override
    public ToolModelCompletion completeWithTools(String systemPrompt, List<ToolMessage> messages,
            List<ToolDefinition> tools, int maxOutputTokens, long timeoutMillis)
            throws IOException, InterruptedException {
        if (timeoutMillis <= 0 || requestTimeoutMillis <= 0) {
            throw new IllegalArgumentException("模型请求剩余时间与配置超时必须为正数");
        }
        if (!profile.toolCalling()) throw ModelCallException.diagnosed(
                ModelCallException.FailureCode.MODEL_CAPABILITY_UNSUPPORTED,"当前模型配置未启用工具调用");
        var payload = new ObjectMapper().readTree(ChatCompletionsProtocol.encodeRequest(model, systemPrompt, messages, tools, maxOutputTokens));
        applyOptions((tools.jackson.databind.node.ObjectNode) payload, maxOutputTokens);
        String body = new ObjectMapper().writeValueAsString(payload);
        return ChatCompletionsProtocol.decodeResponse(
                sendCompletionPayload(body, Math.min(requestTimeoutMillis, timeoutMillis)));
    }

    public String chat(List<ChatMessage> chatMessages) throws IOException, InterruptedException {
        return chat(BuiltinPrompt.DEFAULT_CHAT.text(), chatMessages);
    }

    public String chat(String systemPrompt, List<ChatMessage> chatMessages)
            throws IOException, InterruptedException {
        // 保留既有 String 接口。需要完整生成的任务显式使用 complete。
        var root = new ObjectMapper().readTree(requestCompletion(systemPrompt, chatMessages));
        return root.get("choices").get(0).get("message").get("content").asString();
    }

    public ModelCompletion complete(String systemPrompt, List<ChatMessage> chatMessages)
            throws IOException, InterruptedException {
        return decodeCompletion(requestCompletion(systemPrompt, chatMessages));
    }

    /** Provider JSON mode constrains syntax only; callers still validate their task schema and evidence. */
    public ModelCompletion completeJson(String systemPrompt, List<ChatMessage> chatMessages)
            throws IOException, InterruptedException {
        return decodeCompletion(requestCompletion(systemPrompt, chatMessages, MAX_OUTPUT_TOKENS, true));
    }
    @Override
    public ModelCompletion completeJson(String systemPrompt,List<ChatMessage> messages,int maxOutputTokens)
            throws IOException,InterruptedException {
        if(maxOutputTokens<=0)throw new IllegalArgumentException("输出token预算必须为正数");
        return decodeCompletion(requestCompletion(systemPrompt,messages,maxOutputTokens,true));
    }

    /** Output budget belongs to the task; short decisions keep the existing default. */
    public ModelCompletion complete(String systemPrompt, List<ChatMessage> chatMessages, int maxOutputTokens)
            throws IOException, InterruptedException {
        if (maxOutputTokens <= 0) throw new IllegalArgumentException("输出token预算必须为正数");
        return decodeCompletion(requestCompletion(systemPrompt, chatMessages, maxOutputTokens));
    }

    private ModelCompletion decodeCompletion(String raw) {
        try {
            var root = COMPLETION_MAPPER.readTree(raw);
            if (root == null || !root.path("choices").isArray() || root.path("choices").isEmpty()) {
                throw ModelCallException.diagnosed(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE,"模型响应缺少生成结果");
            }
            var choice = root.path("choices").get(0);
            var message = choice.path("message");
            var content = message.path("content");
            var reason = choice.path("finish_reason");
            var tools = message.path("tool_calls");
            if (!message.isObject()
                    || (!content.isMissingNode() && !content.isNull() && !content.isTextual())
                    || (!reason.isMissingNode() && !reason.isNull() && !reason.isTextual())
                    || (!tools.isMissingNode() && !tools.isNull() && !tools.isArray())) {
                throw ModelCallException.diagnosed(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE,"模型生成结果字段无效");
            }
            return new ModelCompletion(content.isTextual() ? content.asString() : null,
                    reason.isTextual() ? reason.asString() : null, tools.isArray() && !tools.isEmpty());
        } catch (tools.jackson.core.JacksonException e) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.INVALID_PROVIDER_RESPONSE,"模型响应不是有效的 JSON", e);
        }
    }

    /** 厂商 HTTP 传输边界；完整响应交给不同任务按自身契约读取。 */
    protected String requestCompletion(String systemPrompt, List<ChatMessage> chatMessages)
            throws IOException, InterruptedException {
        return requestCompletion(systemPrompt, chatMessages, MAX_OUTPUT_TOKENS);
    }

    protected String requestCompletion(String systemPrompt, List<ChatMessage> chatMessages, int maxOutputTokens)
            throws IOException, InterruptedException {
        return requestCompletion(systemPrompt, chatMessages, maxOutputTokens, false);
    }

    private String requestCompletion(String systemPrompt, List<ChatMessage> chatMessages,
            int maxOutputTokens, boolean jsonOutput) throws IOException, InterruptedException {
        ObjectMapper mapper = new ObjectMapper();
        var payload = mapper.createObjectNode();
        payload.put("model",model);
        payload.put("max_tokens",maxOutputTokens);
        payload.put("stream",false);
        applyOptions(payload, maxOutputTokens);
        if (jsonOutput && profile.jsonOutput() == ModelProfile.JsonOutput.JSON_OBJECT)
            payload.putObject("response_format").put("type", "json_object");

        var messages = payload.putArray("messages");
        messages.addObject()
                .put("role","system")
                .put("content", systemPrompt);
        for (ChatMessage message : chatMessages) {
            messages.addObject()
                    .put("role",message.role())
                    .put("content",message.content());
        }

        String body = mapper.writeValueAsString(payload);
        return sendCompletionPayload(body, requestTimeoutMillis);
    }

    private void applyOptions(tools.jackson.databind.node.ObjectNode payload, int budget) {
        if (profile.thinking() == ModelProfile.Thinking.DISABLED)
            payload.putObject("thinking").put("type","disabled");
        if (profile.thinking() == ModelProfile.Thinking.ENABLE_THINKING_FALSE)
            payload.put("enable_thinking",false);
        if (profile.tokenParameter() == ModelProfile.TokenParameter.MAX_COMPLETION_TOKENS) {
            payload.remove("max_tokens");
            payload.put("max_completion_tokens",budget);
        }
    }

    /** Shared HTTP boundary; offline tests override this method without accessing the network. */
    protected String sendCompletionPayload(String body, long timeoutMillis)
            throws IOException, InterruptedException {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("模型请求超时必须为正数");
        String apiKey = credentials.get();
        if (apiKey != null && (apiKey.length() > 8192 || apiKey.chars().anyMatch(Character::isISOControl)))
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_CONFIGURATION_INVALID,
                    "模型凭据配置无效，请重新检查密钥");
        var builder = HttpRequest.newBuilder().uri(URI.create(profile.endpoint()))
                .timeout(Duration.ofMillis(timeoutMillis))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (apiKey != null && !apiKey.isBlank()) builder.header("Authorization", "Bearer " + apiKey);
        HttpRequest request = builder.build();

        HttpResponse<String> response;
        long started = System.nanoTime();
        try{
            response = http.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }catch(HttpTimeoutException e){
            logTransportFailure(request, started, timeoutMillis, ModelCallException.FailureCode.MODEL_TIMEOUT, e);
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_TIMEOUT,"模型请求超时", e);
        }catch(IOException e){
            logTransportFailure(request, started, timeoutMillis, ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED, e);
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,"与模型服务通信失败", e);
        }

        log.info("Model HTTP response: host={} model={} status={} protocol={} elapsedMs={}",
                request.uri().getHost(), model, response.statusCode(), response.version(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        if (response.statusCode() !=200) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.PROVIDER_HTTP_ERROR,
                    "模型服务请求失败,HTTP"+response.statusCode());

        }

        return response.body();
    }

    private void logTransportFailure(HttpRequest request, long started, long timeoutMillis,
            ModelCallException.FailureCode code, IOException failure) {
        // Exception messages may include request details. Only record exception types.
        var types = new StringJoiner(" -> ");
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 8; depth++) {
            types.add(cause.getClass().getName());
            cause = cause.getCause();
        }
        log.warn("Model HTTP failure: host={} model={} code={} elapsedMs={} timeoutMs={} exceptions={}",
                request.uri().getHost(), model, code,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), timeoutMillis, types);
    }

}
