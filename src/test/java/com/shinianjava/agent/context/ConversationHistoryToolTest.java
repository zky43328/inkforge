package com.shinianjava.agent.context;

import com.shinianjava.agent.tool.memory.ConversationHistoryTool;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ConversationHistoryToolTest {
    DialogueContext context(String work,String conversation,List<ChatMessage> messages) {
        return new DialogueContext(new Work(work,"虚构测试"),conversation,new WorkRequirementSnapshot(work,0,List.of()),
                new OutlineReviewSnapshot(work,List.of()),messages);
    }
    @Test void archiveIsScopedFrozenAndPaginatedWithOriginalSources() {
        var originals=new ArrayList<ChatMessage>();
        for(int i=0;i<12;i++)originals.add(new ChatMessage(i%2==0?"user":"assistant","原话"+i));
        originals.add(new ChatMessage("user","回顾"));
        var bound=new ConversationHistoryTool().bind(context("work-a","conversation-a",originals));
        originals.set(0,new ChatMessage("user","后来的变化"));
        var result=bound.execute("{\"beforeIndex\":6,\"limit\":6}");
        var payload=new ObjectMapper().readTree(result.content());
        assertEquals("OK",result.status());assertEquals("work-a",payload.path("workId").asString());
        assertEquals("conversation-a",payload.path("conversationId").asString());
        assertEquals("原话0",payload.path("messages").get(0).path("content").asString());
        assertEquals(0,payload.path("nextBeforeIndex").asInt());assertFalse(payload.path("hasEarlier").asBoolean());
        assertEquals(5,payload.path("messages").get(5).path("messageIndex").asInt());
    }
    @Test void toolOnlyReturnsBoundConversationAndMarksUnicodeTruncation() {
        var a=new ConversationHistoryTool().bind(context("a","ca",List.of(new ChatMessage("user","🌟".repeat(1200)),new ChatMessage("user","回顾"))));
        var b=new ConversationHistoryTool().bind(context("b","cb",List.of(new ChatMessage("user","别的作品"),new ChatMessage("user","回顾"))));
        var node=new ObjectMapper().readTree(a.execute("{\"beforeIndex\":1,\"limit\":1}").content());
        String text=node.path("messages").get(0).path("content").asString();
        assertEquals(1000,text.codePointCount(0,text.length()));
        assertTrue(node.path("messages").get(0).path("truncated").asBoolean());
        assertFalse(a.execute("{\"beforeIndex\":1,\"limit\":1}").content().contains("别的作品"));
        assertTrue(b.execute("{\"beforeIndex\":1,\"limit\":1}").content().contains("别的作品"));
    }
    @ParameterizedTest @ValueSource(strings={"{}","null","[]","{} {}",
        "{\"beforeIndex\":1,\"limit\":1,\"workId\":\"other\"}",
        "{\"beforeIndex\":1,\"beforeIndex\":0,\"limit\":1}",
        "{\"beforeIndex\":2,\"limit\":1}","{\"beforeIndex\":-1,\"limit\":1}",
        "{\"beforeIndex\":1,\"limit\":7}","{\"beforeIndex\":1.5,\"limit\":1}"})
    void rejectsScopeInjectionAndInvalidPagination(String args) {
        var tool=new ConversationHistoryTool().bind(context("a","c",List.of(new ChatMessage("user","旧原话"),new ChatMessage("user","回顾"))));
        assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute(args).status());
    }
    @Test void emptyPageDoesNotFabricateHistory() {
        var tool=new ConversationHistoryTool().bind(context("a","c",List.of(new ChatMessage("user","回顾"))));
        assertEquals("NOT_FOUND",tool.execute("{\"beforeIndex\":0,\"limit\":1}").status());
    }
}
