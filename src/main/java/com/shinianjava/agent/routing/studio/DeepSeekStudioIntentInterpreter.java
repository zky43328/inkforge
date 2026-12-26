package com.shinianjava.agent.routing.studio;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.context.ConversationMemory;

import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.*;
import static com.shinianjava.llm.ModelCallException.FailureCode.*;

/** Semantic domain routing. No keyword matching, tool execution or acceptance permission. */
@Component
public final class DeepSeekStudioIntentInterpreter implements StudioIntentInterpreter {
    public static final String PROMPT_VERSION=BuiltinPrompt.STUDIO_DOMAIN.version();
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String PROMPT = BuiltinPrompt.STUDIO_DOMAIN.text();
    private final ModelClient client;
    public DeepSeekStudioIntentInterpreter(ModelClient client){this.client=client;}
    public Decision interpret(Input input) {
        try {
            record Reference(ConversationMemory.Window memory,Object displayedOutline,Object publication,Object chapterLibrary,Object displayedChapter,Object pendingMemoryCorrection){}
            String payload=JSON.writeValueAsString(new Reference(input.memory(),input.displayedOutline(),
                    input.publication(),input.chapterLibrary(),input.displayedChapter(),input.pendingMemoryCorrection()));
            var current=input.messages().get(input.messages().size()-1);
            if((long)payload.getBytes(StandardCharsets.UTF_8).length+current.content().getBytes(StandardCharsets.UTF_8).length>131072)throw invalid(MODEL_INPUT_TOO_LARGE);
            String output=client.completeJson(PROMPT,List.of(new ChatMessage("user",payload),current),1024).requireCompleteText();
            JsonNode node;
            try { node=JSON.readTree(output); }
            catch (tools.jackson.core.JacksonException e) { throw invalid(INVALID_DECISION_JSON); }
            if(node==null || !node.isObject() || node.size()!=3 || !node.has("route") || !node.has("quote") || !node.has("reply"))throw invalid(INVALID_DECISION_FIELDS);
            if(!node.get("route").isTextual() || !node.get("quote").isTextual())throw invalid(INVALID_DECISION_VALUE);
            Route route;
            try { route=Route.valueOf(node.get("route").asString()); }
            catch (IllegalArgumentException e) { throw invalid(INVALID_DECISION_ACTION); }
            String quote=node.get("quote").asString();
            String author=input.messages().get(input.messages().size()-1).content();
            if(quote.isBlank() || quote.length()>2000 || !author.contains(quote))throw invalid(INVALID_DECISION_EVIDENCE);
            String reply=null;
            if(route==Route.CHAT) {
                if(!node.get("reply").isTextual())throw invalid(INVALID_DECISION_REPLY);
                reply=node.get("reply").asString();
                if(reply.isBlank() || reply.length()>2000)throw invalid(INVALID_DECISION_REPLY);
            } else if(!node.get("reply").isNull())throw invalid(INVALID_DECISION_REPLY);
            return new Decision(route,quote,reply);
        } catch(ModelCallException e){throw e.atStage(ModelCallException.Stage.STUDIO_ROUTING);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw invalid(MODEL_INTERRUPTED);}
        catch(java.net.http.HttpTimeoutException e){throw invalid(MODEL_TIMEOUT);}
        catch(IOException e){throw invalid(MODEL_TRANSPORT_FAILED);}
    }
    private static ModelCallException invalid(ModelCallException.FailureCode code){
        return ModelCallException.diagnosed(code,"工作台领域判断失败，未执行创作操作")
                .atStage(ModelCallException.Stage.STUDIO_ROUTING);
    }
}
