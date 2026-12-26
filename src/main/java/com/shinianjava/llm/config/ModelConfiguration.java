package com.shinianjava.llm.config;

import com.shinianjava.llm.ModelClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.core.env.Environment;
import java.net.URI;

@Configuration
public class ModelConfiguration {
    @Bean ModelSettingsService modelSettingsService(Environment env) {
        String endpoint=env.getProperty("llm.endpoint","https://api.deepseek.com/chat/completions");
        boolean deepseek;
        try { deepseek="api.deepseek.com".equalsIgnoreCase(URI.create(endpoint).getHost()); }
        catch(IllegalArgumentException e) { throw new IllegalArgumentException("模型接口地址无效"); }
        String thinking=env.getProperty("llm.thinking","AUTO");
        var profile=new ModelProfile(env.getProperty("llm.label","默认模型"),endpoint,
                env.getProperty("llm.model",env.getProperty("deepseek.model","deepseek-flash")),
                env.getProperty("llm.request-timeout-millis",Long.class,env.getProperty("deepseek.request-timeout-millis",Long.class,60000L)),
                ModelProfile.JsonOutput.valueOf(env.getProperty("llm.json-output","JSON_OBJECT")),
                "AUTO".equals(thinking)?(deepseek?ModelProfile.Thinking.DISABLED:ModelProfile.Thinking.OMIT):ModelProfile.Thinking.valueOf(thinking),
                ModelProfile.TokenParameter.valueOf(env.getProperty("llm.token-parameter","MAX_TOKENS")),
                env.getProperty("llm.tool-calling",Boolean.class,true));
        var snapshot=java.nio.file.Path.of(env.getProperty("storage.snapshot-file","data/writing-snapshot.json"));
        var file=java.nio.file.Path.of(env.getProperty("storage.model-profiles-file",
                snapshot.resolveSibling("model-profiles.json").toString()));
        return new ModelSettingsService(profile,env.getProperty("llm.api-key-env",deepseek?"DEEPSEEK_API_KEY":"LLM_API_KEY"),
                System::getenv,new ModelSettingsFile(file));
    }
    @Bean @ConditionalOnMissingBean(ModelClient.class)
    ModelClient modelClient(ModelSettingsService settings){return new ModelRouter(settings);}
}
