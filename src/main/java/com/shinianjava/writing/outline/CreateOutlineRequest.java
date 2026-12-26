package com.shinianjava.writing.outline;

public record CreateOutlineRequest(String content, Integer sourceMessageIndex,String sourceConversationId) {
    public CreateOutlineRequest(String content,Integer sourceMessageIndex){this(content,sourceMessageIndex,null);}
}
