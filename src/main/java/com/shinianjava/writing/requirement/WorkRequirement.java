package com.shinianjava.writing.requirement;

public record WorkRequirement(
        String workId,
        String key, // 表示哪一项要求,例如属于结局
        String value, // 明确的要求,例如"温暖的结局,保持悬疑感"
        String sourceConversationId, // 来自哪个会话
        int sourceMessageIndex // 来自历史中的哪条消息
         ) {
}
