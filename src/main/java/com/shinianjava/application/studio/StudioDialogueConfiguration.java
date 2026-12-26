package com.shinianjava.application.studio;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;
import com.shinianjava.agent.harness.DialogueTool;
import com.shinianjava.agent.tool.outline.AcceptedOutlineTool;
import org.springframework.beans.factory.annotation.Value;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.application.discussion.OutlineDiscussionGenerator;
import com.shinianjava.application.outline.*;
import com.shinianjava.application.outline.generation.OutlineRevisionGenerator;
import com.shinianjava.application.outline.session.OutlineReviewSessionService;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.*;
import com.shinianjava.llm.ModelClient;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;

@Configuration
public class StudioDialogueConfiguration {
    @Bean
    DialogueTool dialogueOutlineTool(OutlineVersionService outlines,
            @Value("${agent.readonly.max-outline-chars:16000}") int outlineChars,
            @Value("${agent.readonly.max-arguments-bytes:4096}") int arguments) {
        return context -> new AcceptedOutlineTool(outlines, context.outlines(), outlineChars, arguments);
    }

    @Bean @ConditionalOnMissingBean(OutlineIntentInterpreter.class)
    OutlineIntentInterpreter studioOutlineInterpreter(ModelClient client){return new DeepSeekOutlineIntentInterpreter(client);}

    /** The dialogue studio explicitly uses V2. Legacy review endpoints retain their existing switch. */
    @Bean
    OutlineReviewSessionService studioOutlineSessions(WorkConversationService conversations, WorkRequirementService requirements,
            OutlineVersionService versions, OutlineIntentInterpreter interpreter,
            OutlineDiscussionGenerator discussion, OutlineRevisionGenerator revision) {
        return new OutlineReviewSessionService(conversations,requirements,versions,
                new OutlineReviewService(interpreter,new OutlineRoutingPolicy(0.8),versions),discussion,revision,true);
    }
}
