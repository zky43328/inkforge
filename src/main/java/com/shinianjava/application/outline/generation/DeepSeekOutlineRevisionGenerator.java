package com.shinianjava.application.outline.generation;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.context.StudioTurnResources;
import static com.shinianjava.agent.context.StudioTurnResources.Purpose.OUTLINE_GENERATION;

import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;

public final class DeepSeekOutlineRevisionGenerator implements OutlineRevisionGenerator {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROMPT = BuiltinPrompt.OUTLINE_REVISION.text();
    private final ModelClient client;
    private final int maxOutputTokens;
    public DeepSeekOutlineRevisionGenerator(ModelClient client, int maxOutputTokens) {
        if (maxOutputTokens <= 0) throw new IllegalArgumentException("大纲输出token预算必须为正数");
        this.client = client;
        this.maxOutputTokens = maxOutputTokens;
    }

    @Override public String generate(OutlineRevisionInput input, OutlineRoutingObservation observation) {
        String payload = StudioTurnResources.modelJson(MAPPER, input.modelReference(), OUTLINE_GENERATION);
        if(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+input.messages().get(input.messages().size()-1).content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>262144)
            throw new ModelCallException("大纲上下文超过预算");
        return observation.measure("REVISION_MODEL_CALL", () -> {
            try {
                return client.complete(StudioTurnResources.prompt(PROMPT, OUTLINE_GENERATION),
                        List.of(new ChatMessage("user", payload),input.messages().get(input.messages().size()-1)), maxOutputTokens).requireCompleteText();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ModelCallException("大纲修订请求已中断", e);
            } catch (IOException e) {
                throw new ModelCallException("大纲修订请求失败", e);
            }
        });
    }
}
