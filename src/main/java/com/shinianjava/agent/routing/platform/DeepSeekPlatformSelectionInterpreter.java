package com.shinianjava.agent.routing.platform;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Component
public final class DeepSeekPlatformSelectionInterpreter implements PlatformSelectionInterpreter {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String PROMPT = BuiltinPrompt.PLATFORM_SELECTION.text();
    private final ModelClient client;
    public DeepSeekPlatformSelectionInterpreter(ModelClient client) { this.client = client; }
    @Override public String modelName() { return client.modelName(); }
    @Override public PlatformSelectionDecision interpret(PlatformSelectionInput input) {
        String facts = JSON.writeValueAsString(input.modelReference());
        if ((long) PROMPT.getBytes(StandardCharsets.UTF_8).length + facts.getBytes(StandardCharsets.UTF_8).length + input.messages().get(input.messages().size()-1).content().getBytes(StandardCharsets.UTF_8).length > 131072)
            throw new PlatformInterpretationException("INPUT_BUDGET_EXCEEDED");
        String raw;
        try {
            raw = client.complete(PROMPT, List.of(new ChatMessage("user", facts),input.messages().get(input.messages().size()-1)), 1024).requireCompleteText();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new PlatformInterpretationException("MODEL_CALL_FAILED");
        } catch (IOException communicationFailure) {
            throw new PlatformInterpretationException("MODEL_CALL_FAILED");
        } catch (ModelCallException failure) {
            throw new PlatformInterpretationException(switch (failure.failureCode()) {
                case OUTPUT_TRUNCATED -> "OUTPUT_TRUNCATED";
                case TOOL_CALLS_NOT_SUPPORTED, EMPTY_MODEL_OUTPUT, UNEXPECTED_FINISH_REASON -> "MODEL_OUTPUT_INVALID";
                default -> "MODEL_CALL_FAILED";
            });
        }
        try {
            var root = JSON.readTree(raw);
            fields(root, Set.of("schemaVersion", "action", "profileId", "reason", "evidence"));
            if (!PlatformSelectionDecision.SCHEMA_VERSION.equals(text(root.get("schemaVersion"), 64))) throw invalid();
            var action = PlatformSelectionDecision.Action.valueOf(text(root.get("action"), 32));
            String profile = root.get("profileId").isNull() ? null : text(root.get("profileId"), 64);
            String reason = text(root.get("reason"), 1000);
            var array = root.get("evidence");
            if (!array.isArray() || array.isEmpty() || array.size() > 3) throw invalid();
            var evidence = new ArrayList<PlatformSelectionDecision.Evidence>();
            for (var item : array) {
                fields(item, Set.of("messageIndex", "quote"));
                var index = item.get("messageIndex");
                if (!index.isIntegralNumber() || !index.canConvertToInt()) throw invalid();
                evidence.add(new PlatformSelectionDecision.Evidence(index.asInt(), text(item.get("quote"), 2000)));
            }
            return PlatformSelectionValidator.validate(input, new PlatformSelectionDecision(action, profile, reason, evidence));
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException malformed) { throw invalid(); }
    }
    private static String text(JsonNode node, int max) {
        if (node == null || !node.isTextual() || node.asString().isBlank() || node.asString().length() > max) throw invalid();
        return node.asString();
    }
    private static void fields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || !node.propertyNames().equals(expected)) throw invalid();
    }
    private static PlatformInterpretationException invalid() { return new PlatformInterpretationException("MODEL_OUTPUT_INVALID"); }
}
