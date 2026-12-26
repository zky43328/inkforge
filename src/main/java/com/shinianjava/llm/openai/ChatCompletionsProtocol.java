package com.shinianjava.llm.openai;

import com.shinianjava.llm.toolcalling.*;

import com.shinianjava.llm.ModelCallException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static com.shinianjava.llm.ModelCallException.FailureCode.*;

/** Pure provider protocol. Parameter semantics and business permission belong to the tool executor. */
public final class ChatCompletionsProtocol {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private ChatCompletionsProtocol() {}

    public static String encodeRequest(String model, String systemPrompt, List<ToolMessage> messages,
            List<ToolDefinition> tools, int maxOutputTokens) {
        if (model == null || model.isBlank() || systemPrompt == null || maxOutputTokens <= 0) {
            throw new IllegalArgumentException("模型、提示词或输出预算无效");
        }
        var inputMessages = List.copyOf(messages);
        var definitions = List.copyOf(tools);
        if (inputMessages.isEmpty()) {
            throw new IllegalArgumentException("工具路径必须提供消息");
        }
        validateAssociations(inputMessages);
        var root = MAPPER.createObjectNode();
        root.put("model", model);
        root.put("max_tokens", maxOutputTokens);
        root.put("stream", false);
        var wireMessages = root.putArray("messages");
        wireMessages.addObject().put("role", "system").put("content", systemPrompt);
        for (var message : inputMessages) {
            var wire = wireMessages.addObject().put("role", message.role());
            if (message.content() == null) wire.putNull("content");
            else wire.put("content", message.content());
            if (!message.toolCalls().isEmpty()) {
                var calls = wire.putArray("tool_calls");
                for (var call : message.toolCalls()) {
                    calls.addObject().put("id", call.id()).put("type", call.type())
                            .putObject("function").put("name", call.name()).put("arguments", call.arguments());
                }
            }
            if (message.toolCallId() != null) wire.put("tool_call_id", message.toolCallId());
        }
        // With no offered tools, keep the completed tool transcript as evidence for a plain answer.
        if (definitions.isEmpty()) return MAPPER.writeValueAsString(root);
        root.put("tool_choice", "auto");
        var wireTools = root.putArray("tools");
        var names = new HashSet<String>();
        for (var definition : definitions) {
            if (!names.add(definition.name())) throw new IllegalArgumentException("工具注册名称不能重复");
            ObjectNode parameters = readParameters(definition.parametersJson());
            wireTools.addObject().put("type", "function").putObject("function")
                    .put("name", definition.name()).put("description", definition.description())
                    .set("parameters", parameters);
        }
        return MAPPER.writeValueAsString(root);
    }

    public static ToolModelCompletion decodeResponse(String raw) {
        try {
            var root = MAPPER.readTree(raw);
            if (root == null || !root.isObject() || !root.path("choices").isArray()
                    || root.path("choices").size() != 1) {
                throw invalidResponse();
            }
            var choice = root.path("choices").get(0);
            String reason = requiredText(choice.path("finish_reason"));
            if ("length".equals(reason)) {
                throw ModelCallException.diagnosed(OUTPUT_TRUNCATED, OUTPUT_TRUNCATED.description());
            }
            var message = choice.path("message");
            var content = message.path("content");
            var wireCalls = message.path("tool_calls");
            if (!message.isObject() || !"assistant".equals(requiredText(message.path("role")))
                    || (!content.isMissingNode() && !content.isNull() && !content.isTextual())
                    || (!wireCalls.isMissingNode() && !wireCalls.isNull() && !wireCalls.isArray())) {
                throw invalidResponse();
            }
            List<ToolCall> calls = new ArrayList<>();
            if (wireCalls.isArray()) {
                for (var call : wireCalls) {
                    var function = call.path("function");
                    if (!call.isObject() || !function.isObject()) throw invalidResponse();
                    calls.add(new ToolCall(requiredText(call.path("id")), requiredText(call.path("type")),
                            requiredText(function.path("name")), requiredText(function.path("arguments"))));
                }
            }
            String text = content.isTextual() ? content.asString() : null;
            if ("stop".equals(reason) && calls.isEmpty() && (text == null || text.isBlank())) {
                throw ModelCallException.diagnosed(EMPTY_MODEL_OUTPUT, EMPTY_MODEL_OUTPUT.description());
            }
            // Check mismatched empty tool turns before constructing a message that needs text or calls.
            if ("tool_calls".equals(reason) && calls.isEmpty()) throw invalidResponse();
            if (!"stop".equals(reason) && !"tool_calls".equals(reason)) {
                throw ModelCallException.diagnosed(UNEXPECTED_FINISH_REASON, UNEXPECTED_FINISH_REASON.description());
            }
            return new ToolModelCompletion(ToolMessage.assistant(text, calls), reason);
        } catch (JacksonException | IllegalArgumentException e) {
            throw ModelCallException.diagnosed(INVALID_PROVIDER_RESPONSE, INVALID_PROVIDER_RESPONSE.description(), e);
        }
    }

    private static ObjectNode readParameters(String raw) {
        try {
            var schema = MAPPER.readTree(raw);
            if (!(schema instanceof ObjectNode object) || !"object".equals(schema.path("type").asString())) {
                throw new IllegalArgumentException("工具参数schema必须是object类型");
            }
            return object;
        } catch (JacksonException e) {
            throw new IllegalArgumentException("工具参数schema不是单个有效JSON对象", e);
        }
    }

    private static void validateAssociations(List<ToolMessage> messages) {
        var seen = new HashSet<String>();
        var pending = new HashSet<String>();
        for (var message : messages) {
            if ("tool".equals(message.role())) {
                if (!pending.remove(message.toolCallId())) {
                    throw new IllegalArgumentException("工具结果没有对应的待处理调用，或已重复返回");
                }
            } else {
                if (!pending.isEmpty()) throw new IllegalArgumentException("必须先回传上一条assistant的全部工具结果");
                for (var call : message.toolCalls()) {
                    if (!seen.add(call.id())) throw new IllegalArgumentException("运行内工具调用ID不能重复");
                    pending.add(call.id());
                }
            }
        }
        if (!pending.isEmpty()) throw new IllegalArgumentException("再次调用模型前必须提供全部工具结果");
    }

    private static String requiredText(JsonNode value) {
        if (!value.isTextual()) throw invalidResponse();
        return value.asString();
    }

    private static ModelCallException invalidResponse() {
        return ModelCallException.diagnosed(INVALID_PROVIDER_RESPONSE, INVALID_PROVIDER_RESPONSE.description());
    }
}
