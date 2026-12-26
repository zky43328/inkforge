package com.shinianjava.application.outline;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.application.discussion.DeepSeekOutlineDiscussionGenerator;
import com.shinianjava.application.discussion.OutlineDiscussionGenerator;
import com.shinianjava.application.outline.generation.DeepSeekOutlineRevisionGenerator;
import com.shinianjava.application.outline.generation.OutlineRevisionGenerator;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.agent.routing.outline.classification.OutlineAdoptionIntentDetector;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.agent.routing.outline.classification.DeepSeekOutlineIntentClassifier;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.agent.routing.outline.classification.DeepSeekOutlineIntentInterpreter;
import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;
import com.shinianjava.writing.outline.OutlineVersionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 大纲审阅链路的组合根。
 *
 * <p>把规则分类器和策略阈值集中配置，后续替换成结构化模型分类器时，
 * 不需要让 Controller 或版本服务知道具体实现。</p>
 */
@Configuration
public class OutlineReviewConfiguration {

    @Bean
    @ConditionalOnProperty(
            prefix = "deepseek.outline-intent", name = "enabled", havingValue = "true")
    OutlineIntentClassifier deepSeekOutlineIntentClassifier(ModelClient client) {
        return new DeepSeekOutlineIntentClassifier(client);
    }

    @Bean
    @ConditionalOnMissingBean(OutlineIntentClassifier.class)
    OutlineIntentClassifier outlineIntentClassifier() {
        return new OutlineAdoptionIntentDetector();
    }

    @Bean
    OutlineAdoptionPolicy outlineAdoptionPolicy() {
        return new OutlineAdoptionPolicy(0.8);
    }

    @Bean
    OutlineReviewService outlineReviewService(
            OutlineIntentClassifier classifier,
            OutlineAdoptionPolicy policy,
            OutlineVersionService versionService,
            ModelClient client,
            @Value("${deepseek.outline-intent.enabled:false}") boolean enabled,
            @Value("${deepseek.outline-intent.schema-version:v1}") String schemaVersion) {
        if (!"v1".equals(schemaVersion) && !"v2".equals(schemaVersion)) {
            throw new IllegalArgumentException("意图 schema-version 必须是 v1 或 v2");
        }
        if (enabled && "v2".equals(schemaVersion)) {
            return new OutlineReviewService(new DeepSeekOutlineIntentInterpreter(client),
                    new OutlineRoutingPolicy(0.8), versionService);
        }
        return new OutlineReviewService(classifier, policy, versionService);
    }

    @Bean
    @ConditionalOnMissingBean(OutlineDiscussionGenerator.class)
    OutlineDiscussionGenerator outlineDiscussionGenerator(ModelClient client) {
        return new DeepSeekOutlineDiscussionGenerator(client);
    }

    @Bean
    @ConditionalOnMissingBean(OutlineRevisionGenerator.class)
    OutlineRevisionGenerator outlineRevisionGenerator(ModelClient client,
            @Value("${llm.outline-max-output-tokens:${deepseek.outline-max-output-tokens:8192}}") int maxOutputTokens) {
        return new DeepSeekOutlineRevisionGenerator(client, maxOutputTokens);
    }

    @Bean
    OutlineConversationReviewService outlineConversationReviewService(
            WorkConversationService conversationService,
            OutlineVersionService versionService,
            OutlineReviewService reviewService,
            WorkRequirementService requirementService,
            OutlineDiscussionGenerator discussionGenerator,
            OutlineRevisionGenerator revisionGenerator) {
        return new OutlineConversationReviewService(
                conversationService, versionService, reviewService, requirementService, discussionGenerator, revisionGenerator);
    }
}
