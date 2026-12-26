package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.harness.DialogueTool;
import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.memory.DecisionTimeline;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public final class RequirementHistoryTool implements DialogueTool {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final int MAX_TEXT_CHARACTERS = 800;
    private final WorkRequirementService requirements;

    public RequirementHistoryTool(WorkRequirementService requirements) {
        this.requirements = requirements;
    }

    @Override public ToolExecutor bind(com.shinianjava.agent.context.DialogueContext context) {
        return new ToolExecutor() {
            @Override public ToolDefinition definition() {
                return new ToolDefinition("read_requirement_history",
                        "查当前作品某条已确认要求的最近三次值变更和作者原话。用于回答什么时候、为什么改过。key 使用已确认要求中列出的名称。",
                        """
                        {"type":"object","properties":{"key":{"type":"string","minLength":1,"maxLength":128}},"required":["key"],"additionalProperties":false}
                        """);
            }

            @Override public Result execute(String arguments) {
                String key = readKey(arguments);
                if (key == null) return new Result("INVALID_TOOL_ARGUMENTS", "{\"status\":\"INVALID_TOOL_ARGUMENTS\"}");
                var basis = context.requirements();
                var history = requirements.decisionHistory(context.work().id(), key, basis.version(), 3);
                String status = history.isEmpty() ? "NOT_FOUND" : "OK";
                var output = JSON.createObjectNode().put("status", status).put("key", key)
                        .put("throughVersion", basis.version());
                var changes = output.putArray("changes");
                for (var change : history) {
                    var item = changes.addObject().put("version", change.version());
                    putText(item, "previousValue", change.previousValue());
                    putText(item, "value", change.value());
                    putEvidence(item, "proposal", change.proposal());
                    putEvidence(item, "confirmation", change.confirmation());
                }
                return new Result(status, JSON.writeValueAsString(output));
            }
        };
    }

    private static String readKey(String arguments) {
        if (arguments == null || arguments.length() > 4096) return null;
        try {
            var object = JSON.readTree(arguments);
            if (object == null || !object.isObject() || object.size() != 1 || !object.path("key").isTextual()) return null;
            String key = object.path("key").asString();
            return key.isBlank() || key.length() > 128 || key.chars().anyMatch(Character::isISOControl) ? null : key;
        } catch (JacksonException invalid) {
            return null;
        }
    }

    private static void putEvidence(ObjectNode item, String name, DecisionTimeline.Evidence evidence) {
        if (evidence == null) {
            item.putNull(name);
            return;
        }
        var source = item.putObject(name).put("conversationId", evidence.sourceId()).put("messageIndex", evidence.messageIndex());
        putText(source, "text", evidence.text());
    }

    private static void putText(ObjectNode node, String key, String text) {
        if (text == null) {
            node.putNull(key);
        } else if (text.codePointCount(0, text.length()) > MAX_TEXT_CHARACTERS) {
            node.put(key, text.substring(0, text.offsetByCodePoints(0, MAX_TEXT_CHARACTERS)));
            node.put(key + "Truncated", true);
        } else {
            node.put(key, text);
        }
    }
}
