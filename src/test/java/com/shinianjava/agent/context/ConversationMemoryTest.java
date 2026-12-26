package com.shinianjava.agent.context;

import com.shinianjava.conversation.model.ChatMessage;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ConversationMemoryTest {
    @Test void archivedHistoryExplicitlyReportsWhatHasNoSummaryRatherThanPretendingToRemember() {
        var originals=new ArrayList<ChatMessage>();
        for(int i=0;i<12;i++)originals.add(new ChatMessage(i%2==0?"user":"assistant","原话"+i));
        originals.add(new ChatMessage("user","继续讨论"));
        var payload=new tools.jackson.databind.ObjectMapper().valueToTree(ConversationMemory.window(originals));
        assertTrue(payload.has("gaps"),"归档区间没有摘要时必须显式给出缺口");
        assertEquals(0,payload.path("gaps").get(0).path("fromIndex").asInt());
        assertEquals(4,payload.path("gaps").get(0).path("throughIndex").asInt());
    }
    @Test void boundedRecentWindowKeepsOriginalIndexesAndLeavesOriginalHistoryIntact() {
        var originals=new ArrayList<ChatMessage>();
        for(int i=0;i<20;i++)originals.add(new ChatMessage(i%2==0?"user":"assistant","原话"+i));
        originals.add(new ChatMessage("user","续写第二章"));
        var memory=ConversationMemory.window(originals);
        assertEquals(20,memory.currentAuthorMessageIndex());assertEquals(21,memory.totalMessages());
        assertEquals(12,memory.archivedBeforeIndex());assertEquals(8,memory.recent().size());
        assertEquals(12,memory.recent().get(0).messageIndex());
        assertSame(originals.get(12),memory.recent().get(0).message());
        assertEquals(21,originals.size());
        assertThrows(UnsupportedOperationException.class,()->memory.recent().clear());
    }
    @Test void tooLargeHistoricalMessageIsArchivedWholeRatherThanSilentlyClipped() {
        var originals=List.of(new ChatMessage("user","中".repeat(9000)),new ChatMessage("assistant","待审"),new ChatMessage("user","继续讨论"));
        var memory=ConversationMemory.window(originals);
        assertEquals(1,memory.archivedBeforeIndex());assertEquals(1,memory.recent().size());
        assertEquals("待审",memory.recent().get(0).message().content());
        assertEquals(9000,originals.get(0).content().length());
    }
    @Test void currentAuthorIsNeverCountedAsAnArchivedOrHistoricalMessage() {
        var memory=ConversationMemory.window(List.of(new ChatMessage("user","最新原话")));
        assertEquals(0,memory.currentAuthorMessageIndex());assertEquals(0,memory.archivedBeforeIndex());
        assertTrue(memory.recent().isEmpty());
    }
    @Test void emptyOrAssistantEndedMemoryCannotAuthorizeATurn() {
        assertThrows(IllegalArgumentException.class,()->ConversationMemory.window(List.of()));
        assertThrows(IllegalArgumentException.class,()->ConversationMemory.window(List.of(new ChatMessage("assistant","采用"))));
    }
}
