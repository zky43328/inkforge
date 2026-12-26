package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * 使用模型输出结构化大纲意图的分类器。
 *
 * <p>模型只负责理解自然语言并返回 JSON；它没有版本服务，也不能直接采用大纲。
 * 返回无法解析时降级为低置信度 UNCLEAR，让策略门追问，而不是猜测作者意图。</p>
 */
public final class DeepSeekOutlineIntentClassifier implements OutlineIntentClassifier {

    private static final String SYSTEM_PROMPT = BuiltinPrompt.OUTLINE_LEGACY.text();

    private final ModelClient client;
    private final ObjectMapper mapper;

    public DeepSeekOutlineIntentClassifier(ModelClient client) {
        this(client, new ObjectMapper());
    }

    DeepSeekOutlineIntentClassifier(ModelClient client, ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    @Override
    public OutlineIntentClassification classify(String currentOutline, String userMessage) {
        String input = "当前大纲：\n"
                + safe(currentOutline)
                + "\n\n作者最新消息：\n"
                + safe(userMessage);
        String raw;
        try {
            raw = client.chat(SYSTEM_PROMPT,
                    List.of(new ChatMessage("user", input)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException("大纲意图分类被中断", e);
        } catch (IOException e) {
            throw new ModelCallException("大纲意图分类请求失败", e);
        }

        return parseOrUnclear(raw);
    }

    private OutlineIntentClassification parseOrUnclear(String raw) {
        try {
            JsonNode root = mapper.readTree(removeMarkdownFence(raw));
            if (root == null || !root.isObject()
                    || !root.has("intent")
                    || !root.has("confidence")
                    || !root.has("evidence")
                    || !root.get("intent").isTextual()
                    || !root.get("confidence").isNumber()
                    || !root.get("evidence").isTextual()) {
                return unclear();
            }

            // 用户想做什么：采用、修改或不明确
            OutlineAdoptionIntent intent = OutlineAdoptionIntent.valueOf(
                    root.get("intent").asText().trim().toUpperCase(Locale.ROOT));

            // 模型自报的把握程度
            double confidence = root.get("confidence").asDouble();

            // 用户原话中的判断依据
            String evidence = root.get("evidence").asText();

            // 整理后的修改要求
            String revisionRequest = root.has("revisionRequest")
                    && root.get("revisionRequest").isTextual()
                    ? root.get("revisionRequest").asText()
                    : "";
            return new OutlineIntentClassification(
                    intent, confidence, evidence, revisionRequest);
        } catch (Exception ignored) {
            // 非法结构化输出不能改变任何业务状态，交给策略门进入追问。
            return unclear();
        }
    }

    private OutlineIntentClassification unclear() {
        return new OutlineIntentClassification(
                OutlineAdoptionIntent.UNCLEAR, 0.0, "", "");
    }

    private String removeMarkdownFence(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstLineEnd >= 0 && lastFence > firstLineEnd) {
                return text.substring(firstLineEnd + 1, lastFence).trim();
            }
        }
        return text;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
