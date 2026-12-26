package com.shinianjava.application.discussion.creation;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.application.requirement.change.RequirementChange;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.shinianjava.llm.ModelCallException.FailureCode.*;

@Component
public final class DeepSeekCreativeTurnInterpreter implements CreativeTurnInterpreter {
    public static final String PROMPT_VERSION = BuiltinPrompt.CREATIVE_TURN.version();
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String PROMPT = BuiltinPrompt.CREATIVE_TURN.text();
    private final ModelClient client;
    public DeepSeekCreativeTurnInterpreter(ModelClient client) { this.client = client; }

    @Override public CreativeTurnDecision interpret(FirstOutlineInput input) {
        try {
            var source=input.currentAuthorMessage();
            if(source==null)throw invalid(INVALID_DECISION_EVIDENCE);
            String prompt=PROMPT.replace("CURRENT_AUTHOR_INDEX",Integer.toString(source.messageIndex()));
            var raw = client.completeJson(prompt, input.modelMessages(input.modelReference()))
                    .requireCompleteText();
            return decode(raw, input);
        } catch (ModelCallException e) {
            throw e.atStage(ModelCallException.Stage.CREATIVE_DECISION);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ModelCallException.diagnosed(MODEL_INTERRUPTED,"创作讨论判断已中断", e)
                    .atStage(ModelCallException.Stage.CREATIVE_DECISION);
        } catch (IOException e) {
            throw ModelCallException.diagnosed(MODEL_TRANSPORT_FAILED,"创作讨论判断请求失败", e)
                    .atStage(ModelCallException.Stage.CREATIVE_DECISION);
        }
    }

    private CreativeTurnDecision decode(String raw, FirstOutlineInput input) {
        try {
            JsonNode root = MAPPER.readTree(raw);
            fields(root, Set.of("schemaVersion","action","reason","reply","evidence","requirementKeys","requirementChanges"));
            String schema = text(root.get("schemaVersion"), 64);
            if (!"creative-turn-v2".equals(schema)) throw invalid(INVALID_DECISION_SCHEMA);
            var action = CreativeTurnDecision.Action.valueOf(text(root.get("action"), 64));
            String reason = text(root.get("reason"), 1000);
            boolean generates = action == CreativeTurnDecision.Action.GENERATE_OUTLINE;
            if (generates && !root.get("reply").isNull()) throw invalid(INVALID_DECISION_REPLY);
            String reply = generates ? null : text(root.get("reply"), 4000,INVALID_DECISION_REPLY);
            var evidenceNode = root.get("evidence");
            if (!evidenceNode.isArray() || evidenceNode.isEmpty() || evidenceNode.size() > 3) throw invalid(INVALID_DECISION_EVIDENCE);
            int current = input.messages().size()-1;
            if (current < 0 || !"user".equals(input.messages().get(current).role())) throw invalid(INVALID_DECISION_EVIDENCE);
            var evidence = new ArrayList<CreativeTurnDecision.Evidence>();
            for (var item : evidenceNode) {
                fields(item, Set.of("messageIndex","quote"));
                if (!item.get("messageIndex").isIntegralNumber()
                        || !item.get("messageIndex").canConvertToInt()
                        || item.get("messageIndex").asInt() != current) throw invalid(INVALID_DECISION_EVIDENCE);
                String quote = text(item.get("quote"), 2000,INVALID_DECISION_EVIDENCE);
                if (!input.messages().get(current).content().contains(quote)) throw invalid(INVALID_DECISION_EVIDENCE);
                evidence.add(new CreativeTurnDecision.Evidence(current, quote));
            }
            var keysNode = root.get("requirementKeys");
            if (!keysNode.isArray()) throw invalid(REQUIREMENT_KEYS_NOT_ARRAY);
            var knownKeys = input.requirements().requirements().stream().map(r -> r.key()).toList();
            var keys = new ArrayList<String>();
            for (var keyNode : keysNode) {
                String key = text(keyNode, 256);
                if (!knownKeys.contains(key)) throw invalid(REQUIREMENT_KEY_UNKNOWN);
                if (keys.contains(key)) throw invalid(REQUIREMENT_KEY_DUPLICATE);
                keys.add(key);
            }
            if ((action == CreativeTurnDecision.Action.ASK_REQUIREMENT_CHANGE) != !keys.isEmpty()) throw invalid(REQUIREMENT_KEYS_ACTION_MISMATCH);
            var changesNode=root.get("requirementChanges");
            if(!changesNode.isArray())throw invalid(REQUIREMENT_CHANGES_NOT_ARRAY);
            if(changesNode.size()>8)throw invalid(INVALID_REQUIREMENT_CHANGE);
            var changes=new ArrayList<RequirementChange>();
            var changedKeys=new java.util.HashSet<String>();
            for(var item:changesNode){
                fields(item,Set.of("key","oldValue","newValue","sourceQuote"));
                String key=text(item.get("key"),256),oldValue=text(item.get("oldValue"),4000),
                        newValue=text(item.get("newValue"),4000),quote=text(item.get("sourceQuote"),2000);
                var existing=input.requirements().requirements().stream().filter(r->r.key().equals(key)).findFirst();
                if(existing.isEmpty())throw invalid(REQUIREMENT_KEY_UNKNOWN);
                if(!existing.get().value().equals(oldValue))throw invalid(REQUIREMENT_OLD_VALUE_MISMATCH);
                if(oldValue.equals(newValue))throw invalid(REQUIREMENT_VALUE_UNCHANGED);
                if(!changedKeys.add(key))throw invalid(REQUIREMENT_CHANGE_KEY_DUPLICATE);
                if(!input.messages().get(current).content().contains(quote))throw invalid(REQUIREMENT_CHANGE_QUOTE_MISMATCH);
                changes.add(new RequirementChange(key,oldValue,newValue,quote));
            }
            if(!changedKeys.equals(new java.util.HashSet<>(keys)))throw invalid(REQUIREMENT_CHANGE_KEYS_MISMATCH);
            return new CreativeTurnDecision(schema, action, reason, reply, evidence, keys,changes);
        } catch (tools.jackson.core.JacksonException e) {
            throw ModelCallException.diagnosed(INVALID_DECISION_JSON,"创作讨论判断不是有效的单个JSON对象",e);
        } catch (IllegalArgumentException e) {
            throw ModelCallException.diagnosed(INVALID_DECISION_ACTION,"创作讨论判断动作无效",e);
        }
    }
    private static String text(JsonNode node, int max) {
        return text(node,max,INVALID_DECISION_VALUE);
    }
    private static String text(JsonNode node,int max,ModelCallException.FailureCode code){
        if (node == null || !node.isTextual() || node.asString().isBlank() || node.asString().length()>max)
            throw invalid(code);
        return node.asString();
    }
    private static void fields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || !node.propertyNames().equals(expected)) throw invalid(INVALID_DECISION_FIELDS);
    }
    private static ModelCallException invalid(ModelCallException.FailureCode code) {
        return ModelCallException.diagnosed(code,"创作讨论判断结构或来源证据无效");
    }
}
