package com.shinianjava.agent.routing.outline.model;

/** 只由后端从有效问题构造；模型不得把普通前文中的问题冒充当前待答问题。 */
public record OutlineClarificationContext(
        String id, String targetRef, String originalMessageRef, String originalUserMessage,
        String question, String reasonCode, String revisionRequest) {
}
