package com.shinianjava.llm;

import com.shinianjava.llm.config.ModelProfile;
import com.shinianjava.llm.openai.ChatCompletionsClient;

/** Legacy constructor for historical exercises and recorded evaluation runners; not a Spring bean. */
public class DeepSeekClient extends ChatCompletionsClient {
    public DeepSeekClient(String model, long requestTimeoutMillis) {
        super(ModelProfile.deepSeek(model,requestTimeoutMillis), () -> System.getenv("DEEPSEEK_API_KEY"));
    }
}
