package com.shinianjava.application.outline.question;

import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.ModelClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;

@Configuration
public class OutlineQuestionConfiguration {
    @Bean
    ToolLoop readonlyToolLoop(ModelClient model,
            @Value("${agent.readonly.max-model-calls:3}") int models,
            @Value("${agent.readonly.max-tool-attempts:3}") int attempts,
            @Value("${agent.readonly.max-calls-per-turn:2}") int perTurn,
            @Value("${agent.readonly.max-output-tokens:2048}") int output,
            @Value("${agent.readonly.max-duration-millis:90000}") long duration,
            @Value("${agent.readonly.max-arguments-bytes:4096}") int arguments){
        return new ToolLoop(model,new ToolLoop.Limits(models,attempts,perTurn,output,duration,arguments),System::nanoTime);
    }
}
