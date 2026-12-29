package com.shinianjava.application.discussion;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.context.StudioTurnResources;
import static com.shinianjava.agent.context.StudioTurnResources.Purpose.REFERENCE;

import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;

/** 与意图理解器复用传输客户端，但使用独立的讨论提示词和模型调用阶段。 */
public final class DeepSeekOutlineDiscussionGenerator implements OutlineDiscussionGenerator {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROMPT = BuiltinPrompt.OUTLINE_DISCUSSION.text();
    private final ModelClient client;

    public DeepSeekOutlineDiscussionGenerator(ModelClient client) { this.client = client; }

    @Override public String generate(OutlineDiscussionInput input, OutlineRoutingObservation observation) {
        String payload = StudioTurnResources.modelJson(MAPPER, input.modelReference(), REFERENCE);
        if(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+input.messages().get(input.messages().size()-1).content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>262144)
            throw new ModelCallException("大纲上下文超过预算");
        return observation.measure("DISCUSSION_MODEL_CALL", () -> {
            try {
                String text = client.chat(StudioTurnResources.prompt(PROMPT, REFERENCE),
                        List.of(new ChatMessage("user", payload),input.messages().get(input.messages().size()-1)));
                if (text == null || text.isBlank()) throw new ModelCallException("大纲解释返回空内容，请重新发起操作");
                return text;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ModelCallException("大纲解释请求已中断", e);
            } catch (IOException e) {
                throw new ModelCallException("大纲解释请求失败", e);
            }
        });
    }
}
