package com.shinianjava.application.outline.proposal;

import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.work.WorkService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;

@Configuration
public class OutlineProposalConfiguration {
    @Bean
    OutlineProposalService outlineProposalService(WorkService works,WorkConversationService conversations,
            WorkRequirementService requirements,OutlineVersionService outlines,ModelClient model,
            @Value("${agent.proposal.max-model-calls:3}") int models,
            @Value("${agent.proposal.max-tool-attempts:3}") int attempts,
            @Value("${agent.proposal.max-output-tokens:8192}") int output,
            @Value("${agent.proposal.max-duration-millis:120000}") long duration,
            @Value("${agent.proposal.max-arguments-bytes:65536}") int arguments,
            @Value("${agent.proposal.max-outline-chars:16000}") int outline,
            @Value("${agent.proposal.max-operations:1024}") int operations,
            @Value("${agent.proposal.max-input-bytes:131072}") int input) {
        // Keep the read-only ToolLoop bean unambiguous. This loop belongs only to the proposal service.
        var loop=new ToolLoop(model,new ToolLoop.Limits(models,attempts,1,output,duration,arguments),System::nanoTime);
        return new OutlineProposalService(works,conversations,requirements,outlines,loop,outline,operations,input);
    }
}
