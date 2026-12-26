package com.shinianjava.memory.conversation;

import java.util.List;

/** The caller must guard original messages before append; no model call belongs inside that guard. */
public interface ConversationDigestStore {
    List<ConversationDigest> list(String workId,String conversationId);
    ConversationDigest append(ConversationDigest digest);
}
