package com.shinianjava.application.outline.generation;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;

@Component
public final class DeepSeekFirstOutlineGenerator implements FirstOutlineGenerator {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROMPT = BuiltinPrompt.OUTLINE_FIRST.text();
    private final ModelClient client;
    private final int maxOutputTokens;
    public DeepSeekFirstOutlineGenerator(ModelClient client,
            @Value("${llm.outline-max-output-tokens:${deepseek.outline-max-output-tokens:8192}}") int maxOutputTokens) {
        if (maxOutputTokens <= 0) throw new IllegalArgumentException("大纲输出token预算必须为正数");
        this.client = client;
        this.maxOutputTokens = maxOutputTokens;
    }

    @Override public String generate(FirstOutlineInput input) {
        try {
            return client.complete(PROMPT, input.modelMessages(input.modelReference()), maxOutputTokens)
                    .requireCompleteText();
        } catch (ModelCallException e) {
            throw e.atStage(ModelCallException.Stage.OUTLINE_GENERATION);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INTERRUPTED,
                    "首份大纲生成已中断",e).atStage(ModelCallException.Stage.OUTLINE_GENERATION);
        } catch (IOException e) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,
                    "首份大纲生成请求失败",e).atStage(ModelCallException.Stage.OUTLINE_GENERATION);
        }
    }
}
