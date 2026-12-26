package com.shinianjava.application.outline;

import com.shinianjava.conversation.clarification.OutlineClarification;
import com.shinianjava.conversation.model.ChatMessage;

/**
 * 一次“会话消息驱动的大纲审阅”结果。
 *
 * <p>除了通用的大纲审阅结果，还保留本次处理所使用的作者消息下标，
 * 方便后续把版本来源、审计记录和前端展示对应起来。</p>
 */
public record OutlineConversationReviewResult(
        int sourceMessageIndex,
        String userMessage,
        String currentOutline,
        OutlineReviewResult review,
        String operationId,
        OutlineClarification clarification,
        String routingTraceId,
        ChatMessage assistantMessage,
        NextStep nextStep
) {
    public record NextStep(String setupUrl, String experienceUrl) {}
    public OutlineConversationReviewResult(int sourceMessageIndex, String userMessage,
                                          String currentOutline, OutlineReviewResult review,
                                          String operationId, OutlineClarification clarification, String routingTraceId,
                                          ChatMessage assistantMessage) {
        this(sourceMessageIndex, userMessage, currentOutline, review, operationId, clarification, routingTraceId,
                assistantMessage, null);
    }
    /** Only a location to query afresh; contains no durable readiness or generation permission. */
    public OutlineConversationReviewResult withPublicationNavigation(String work, String conversation) {
        if (review.decision() == null || review.decision().action()
                != com.shinianjava.writing.outline.OutlineAdoptionAction.ADOPT
                || review.changedVersion() == null || review.changedVersion().status()
                != com.shinianjava.writing.outline.OutlineVersionStatus.ACCEPTED) return this;
        String setup = org.springframework.web.util.UriComponentsBuilder
                .fromPath("/works/{work}/conversations/{conversation}/publication-setup")
                .buildAndExpand(work, conversation).encode().toUriString();
        String page = org.springframework.web.util.UriComponentsBuilder.fromPath("/publication-setup.html")
                .queryParam("workId", "{work}").queryParam("conversationId", "{conversation}")
                .buildAndExpand(work, conversation).encode().toUriString();
        return new OutlineConversationReviewResult(sourceMessageIndex, userMessage, currentOutline, review,
                operationId, clarification, routingTraceId, assistantMessage, new NextStep(setup, page));
    }
    public OutlineConversationReviewResult(int sourceMessageIndex, String userMessage,
                                          String currentOutline, OutlineReviewResult review,
                                          String operationId, OutlineClarification clarification, String routingTraceId) {
        this(sourceMessageIndex, userMessage, currentOutline, review, operationId, clarification, routingTraceId, null);
    }
    public OutlineConversationReviewResult(int sourceMessageIndex, String userMessage,
                                          String currentOutline, OutlineReviewResult review) {
        this(sourceMessageIndex, userMessage, currentOutline, review, null, null, null);
    }
    public OutlineConversationReviewResult(int sourceMessageIndex, String userMessage,
                                          String currentOutline, OutlineReviewResult review,
                                          String operationId, OutlineClarification clarification) {
        this(sourceMessageIndex, userMessage, currentOutline, review, operationId, clarification, null);
    }
    public OutlineConversationReviewResult {
        if (sourceMessageIndex < 0) {
            throw new IllegalArgumentException("来源消息下标不能小于 0");
        }
        if (userMessage == null || userMessage.isBlank()) {
            throw new IllegalArgumentException("作者消息不能为空");
        }
        currentOutline = currentOutline == null ? "" : currentOutline;
        if (review == null) {
            throw new IllegalArgumentException("审阅结果不能为空");
        }
    }
}
