package com.shinianjava.application.outline;

/**
 * 会话大纲审阅请求。必须指定作者正在看的版本，修订时另带完整修订稿。
 */
public record ReviewOutlineConversationRequest(
        Integer targetOutlineVersion, String revisedOutlineContent,
        String operationId, Integer sourceMessageIndex, String clarificationId) {
    public ReviewOutlineConversationRequest(Integer targetOutlineVersion, String revisedOutlineContent) {
        this(targetOutlineVersion, revisedOutlineContent, null, null, null);
    }

    public boolean hasOperationIdentity() {
        return operationId != null || sourceMessageIndex != null || clarificationId != null;
    }
}
