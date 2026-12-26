package com.shinianjava.application.requirement.change;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.application.discussion.creation.CreativeTurnDecision.Evidence;
import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.*;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.*;

/** Semantic interpretation is delegated to the model; provenance/structure do not prove intent correctness. */
@Component
public final class RequirementAnswerInterpreter {
    public static final String PROMPT_VERSION=BuiltinPrompt.REQUIREMENT_ANSWER.version();
    private static final ObjectMapper MAPPER=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String PROMPT = BuiltinPrompt.REQUIREMENT_ANSWER.text();
    private final ModelClient client;
    public RequirementAnswerInterpreter(ModelClient client){this.client=client;}
    public RequirementAnswerDecision interpret(RequirementChangeQuestion question,FirstOutlineInput input){
        try{
            String raw=client.complete(PROMPT,input.modelMessages(Map.of("question",question,"input",input.modelReference()))).requireCompleteText();
            return decode(raw,input);
        }catch(InterruptedException ex){
            Thread.currentThread().interrupt();throw new ModelCallException("要求确认判断已中断",ex);
        }catch(IOException ex){throw new ModelCallException("要求确认判断请求失败",ex);}
    }
    private RequirementAnswerDecision decode(String raw,FirstOutlineInput input){
        try{
            var root=MAPPER.readTree(raw);
            fields(root,Set.of("schemaVersion","action","reason","reply","evidence"));
            if(!"requirement-answer-v1".equals(text(root.get("schemaVersion"),64)))throw invalid();
            var action=RequirementAnswerDecision.Action.valueOf(text(root.get("action"),32));
            String reason=text(root.get("reason"),1000),reply=null;
            if(action==RequirementAnswerDecision.Action.CONFIRM){
                if(!root.get("reply").isNull())throw invalid();
            }else reply=text(root.get("reply"),4000);
            var node=root.get("evidence");int current=input.messages().size()-1;
            if(current<0 || !"user".equals(input.messages().get(current).role())
                    || !node.isArray() || node.isEmpty() || node.size()>3)throw invalid();
            var evidence=new ArrayList<Evidence>();
            for(var item:node){
                fields(item,Set.of("messageIndex","quote"));
                var index=item.get("messageIndex");
                if(!index.isIntegralNumber() || !index.canConvertToInt() || index.asInt()!=current)throw invalid();
                String quote=text(item.get("quote"),2000);
                if(!input.messages().get(current).content().contains(quote))throw invalid();
                evidence.add(new Evidence(current,quote));
            }
            return new RequirementAnswerDecision(action,reason,reply,evidence);
        }catch(tools.jackson.core.JacksonException | IllegalArgumentException ex){
            throw new ModelCallException("要求确认判断结构或来源证据无效",ex);
        }
    }
    private static String text(JsonNode node,int max){
        if(node==null || !node.isTextual() || node.asString().isBlank() || node.asString().length()>max)throw invalid();
        return node.asString();
    }
    private static void fields(JsonNode node,Set<String> expected){
        if(node==null || !node.isObject() || !node.propertyNames().equals(expected))throw invalid();
    }
    private static ModelCallException invalid(){return new ModelCallException("要求确认判断结构或来源证据无效");}
}
