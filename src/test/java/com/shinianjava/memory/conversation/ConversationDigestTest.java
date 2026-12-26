package com.shinianjava.memory.conversation;

import com.shinianjava.conversation.model.ChatMessage;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ConversationDigestTest {
    private final List<ChatMessage> source=List.of(new ChatMessage("user","含蓄，但不要冷淡"),new ChatMessage("assistant","可以增加一次握手"));
    private ConversationDigest digest(ConversationDigest.Kind kind,int index,String quote) {
        return new ConversationDigest("work","conversation",0,2,ConversationDigest.hash(source,0,2),"conversation-digest-1","fake",
                List.of(new ConversationDigest.Item(kind,"保留含蓄与情感温度",List.of(new ConversationDigest.Evidence(index,quote)))));
    }
    @Test void originalQuotesAndRolesAreBothRequired() {
        assertTrue(digest(ConversationDigest.Kind.AUTHOR_FEEDBACK,0,"不要冷淡").matches(source));
        assertFalse(digest(ConversationDigest.Kind.AUTHOR_INTENT,1,"增加一次握手").matches(source));
        assertFalse(digest(ConversationDigest.Kind.ASSISTANT_SUGGESTION,0,"不要冷淡").matches(source));
        assertFalse(digest(ConversationDigest.Kind.AUTHOR_INTENT,0,"请改成热情").matches(source));
    }
    @Test void changedSourceCannotReuseAnOldSummary() {
        assertFalse(digest(ConversationDigest.Kind.AUTHOR_FEEDBACK,0,"不要冷淡").matches(
                List.of(new ChatMessage("user","不要含蓄"),source.get(1))));
        assertNotEquals(ConversationDigest.hash(source,0,1),ConversationDigest.hash(source,0,2));
    }
    @Test void duplicateRangeReplaysAndOtherWorksStaySeparate() {
        var store=new InMemoryConversationDigestStore();var first=digest(ConversationDigest.Kind.AUTHOR_FEEDBACK,0,"不要冷淡");
        assertEquals(first,store.append(first));assertEquals(first,store.append(first));
        assertEquals(1,store.list("work","conversation").size());
        assertTrue(store.list("other","conversation").isEmpty());
        assertTrue(store.list("work","other").isEmpty());
    }
    @Test void evidenceOutsideCoverageIsRejected() {
        assertThrows(IllegalArgumentException.class,()->new ConversationDigest("work","conversation",0,1,
                ConversationDigest.hash(source,0,1),"conversation-digest-1","fake",
                List.of(new ConversationDigest.Item(ConversationDigest.Kind.OPEN_QUESTION,"待讨论",
                        List.of(new ConversationDigest.Evidence(1,"增加一次握手"))))));
    }
}
