package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;

/** 只提议语义，不执行写入；非法结构不按关键词降级，也不冒充语义歧义。 */
public final class DeepSeekOutlineIntentInterpreter implements OutlineIntentInterpreter {
    public static final String DECODER_VERSION = "outline-json-v2-decoder-2";
    private static final String LEGACY_DECODER_VERSION = "outline-json-v2-decoder-1";
    public static final String PROMPT_VERSION = BuiltinPrompt.OUTLINE_UNDERSTANDING.version();
    private static final String SYSTEM_PROMPT = BuiltinPrompt.OUTLINE_UNDERSTANDING.text();

    private final ModelClient client;
    private static final ObjectMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public DeepSeekOutlineIntentInterpreter(ModelClient client) { this.client = client; }

    @Override
    public OutlineUnderstanding interpret(OutlineRoutingInput input) {
        return interpret(input, OutlineRoutingObservation.NONE);
    }

    @Override
    public OutlineUnderstanding interpret(OutlineRoutingInput input, OutlineRoutingObservation observation) {
        observation.metadata(new OutlineRoutingObservation.Metadata(DECODER_VERSION, client.modelName(),
                PROMPT_VERSION, promptHash(), ModelClient.DEFAULT_MAX_OUTPUT_TOKENS, client.requestTimeoutMillis()));
        var payload = mapper.createObjectNode();
        payload.put("stage", input.stage());
        var candidates = payload.putArray("candidates");
        input.candidates().forEach(type -> candidates.add(type.name()));
        payload.put("selectedTargetRef", input.targetRef());
        var refs = payload.putArray("allowedTargetRefs");
        input.allowedTargetRefs().stream().sorted().forEach(refs::add);
        payload.put("currentOutline", input.currentOutline());
        payload.put("messageRef", input.messageRef());
        payload.put("userMessage", input.userMessage());
        if(input.memory()!=null)payload.set("memory",mapper.valueToTree(input.memory()));
        var previous = payload.putArray("previousMessages");
        for (var message : input.memory()==null?input.previousMessages():List.<ChatMessage>of()) {
            previous.addObject().put("role", message.role()).put("content", message.content());
        }
        if (input.clarification() == null) {
            payload.putNull("clarification");
        } else {
            var context = input.clarification();
            var question = payload.putObject("clarification");
            question.put("id", context.id());
            question.put("targetRef", context.targetRef());
            question.put("originalMessageRef", context.originalMessageRef());
            question.put("originalUserMessage", context.originalUserMessage());
            question.put("question", context.question());
            question.put("reasonCode", context.reasonCode());
            question.put("revisionRequest", context.revisionRequest());
        }
        String raw = observation.measure("MODEL_CALL", () -> callModel(mapper.writeValueAsString(payload),input.userMessage()));
        observation.rawOutput(raw);
        return observation.measure("PARSE_VALIDATE", () -> parseRecorded(input, raw));
    }

    private String callModel(String payload,String author) {
        try {
            if(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+author.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>262144)
                throw new ModelCallException("大纲理解上下文超过预算");
            return client.chat(SYSTEM_PROMPT, List.of(new ChatMessage("user", payload),new ChatMessage("user",author)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException("大纲意图理解被中断", e);
        } catch (IOException e) {
            throw new ModelCallException("大纲意图理解请求失败", e);
        }
    }

    OutlineUnderstanding parse(OutlineRoutingInput input, String raw) {
        return parseRecorded(input, raw);
    }

    /** 纯解析入口；无客户端实例、网络或存储依赖，供离线回放使用。 */
    public static OutlineUnderstanding parseRecorded(OutlineRoutingInput input, String raw) {
        return parseRecorded(input, raw, DECODER_VERSION);
    }

    /** 指定记录时的解析版本，避免新规则悄悄改写历史错误的回放结果。 */
    public static OutlineUnderstanding parseRecorded(OutlineRoutingInput input, String raw, String decoderVersion) {
        if (!DECODER_VERSION.equals(decoderVersion) && !LEGACY_DECODER_VERSION.equals(decoderVersion)) {
            throw new IllegalArgumentException("没有匹配的原始输出解析版本");
        }
        try {
            if (raw == null || raw.isBlank() || raw.length() > 32768) throw new IllegalArgumentException();
            JsonNode root = mapper.readTree(raw);
            fields(root, "schemaVersion", "status", "intents", "relation", "revisionRequest", "ambiguityCode", "confidence");
            JsonNode list = root.get("intents");
            if (!list.isArray() || list.isEmpty() || list.size() > 5) throw new IllegalArgumentException();
            List<Intent> intents = new ArrayList<>();
            for (JsonNode item : list) {
                fields(item, "type", "targetRef", "evidence");
                JsonNode evidence = item.get("evidence");
                if (!evidence.isArray() || evidence.isEmpty() || evidence.size() > 3) throw new IllegalArgumentException();
                List<Evidence> quotes = new ArrayList<>();
                for (JsonNode quote : evidence) {
                    fields(quote, "messageRef", "quote");
                    quotes.add(new Evidence(text(quote.get("messageRef")), text(quote.get("quote"))));
                }
                intents.add(new Intent(Type.valueOf(text(item.get("type"))), nullableText(item.get("targetRef")), quotes));
            }
            JsonNode confidence = root.get("confidence");
            if (!confidence.isNumber()) throw new IllegalArgumentException();
            String ambiguity = nullableText(root.get("ambiguityCode"));
            var result = new OutlineUnderstanding(text(root.get("schemaVersion")),
                    Status.valueOf(text(root.get("status"))), intents,
                    Relation.valueOf(text(root.get("relation"))), nullableText(root.get("revisionRequest")),
                    ambiguity == null ? null : Ambiguity.valueOf(ambiguity), confidence.asDouble());
            if (LEGACY_DECODER_VERSION.equals(decoderVersion) && result.revisionRequest() == null
                    && result.intents().stream().anyMatch(i -> i.type() == Type.REQUEST_OUTLINE_REVISION)) {
                throw new IllegalArgumentException("旧解析契约要求修订意图必须带修改要求");
            }
            new OutlineUnderstandingValidator().validate(input, result);
            return result;
        } catch (RuntimeException e) {
            // 不暴露原始输出，不将解析或来源失败当作作者语义模糊。
            throw new OutlineModelOutputException();
        }
    }

    public static String promptHash() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(SYSTEM_PROMPT.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static void fields(JsonNode node, String... names) {
        if (node == null || !node.isObject() || node.size() != names.length) throw new IllegalArgumentException();
        for (String name : names) if (!node.has(name)) throw new IllegalArgumentException();
    }

    private static String text(JsonNode value) {
        if (value == null || !value.isTextual()) throw new IllegalArgumentException();
        return value.asText();
    }

    private static String nullableText(JsonNode value) {
        return value.isNull() ? null : text(value);
    }
}
