package com.shinianjava.conversation.clarification;

/** 会话中的澄清问题，与稿件状态分开；当前只在进程内保存。 */
public record OutlineClarification(
        String id, String workId, String conversationId, int targetOutlineVersion,
        String operationId, int sourceMessageIndex, int originalMessageIndex, String originalUserMessage,
        String question, String reasonCode, String revisionRequest,
        Status status, Integer answerMessageIndex, String resolvedByOperationId) {

    public enum Status { WAITING, RESOLVED, INVALIDATED, CANCELLED }

    public OutlineClarification transition(Status next, Integer answer, String operation) {
        return new OutlineClarification(id, workId, conversationId, targetOutlineVersion,
                operationId, sourceMessageIndex, originalMessageIndex, originalUserMessage, question, reasonCode,
                revisionRequest, next, answer, operation);
    }
}
