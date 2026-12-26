package com.shinianjava.application.outline;

import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.generation.FirstOutlineInput;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.*;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Real interpreter and provider decoder; only HTTP transport is replaced. No paid calls. */
class CreativeTurnSourceTest {
    final JsonMapper json=new JsonMapper();
    FirstOutlineInput input() {
        return new FirstOutlineInput(new Work("source-work","灯塔来信"),new WorkRequirementSnapshot("source-work",0,List.of()),
                List.of(new ChatMessage("user","灯塔里有一封信"),new ChatMessage("assistant","你希望怎样结尾？"),
                        new ChatMessage("user","你好"),new ChatMessage("user","保留悬念"),new ChatMessage("user","你好")));
    }
    String provider(int index,String quote) {
        var decision=Map.of("schemaVersion","creative-turn-v2","action","DISCUSS","reason","回应当前作者消息",
                "reply","你好，我们可以继续讨论灯塔来信。","evidence",List.of(Map.of("messageIndex",index,"quote",quote)),
                "requirementKeys",List.of(),"requirementChanges",List.of());
        return json.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason","stop","message",
                Map.of("role","assistant","content",json.writeValueAsString(decision))))));
    }
    @Test void repeatedShortMessagesHaveAnExplicitCurrentSourceInsteadOfRequiringTheModelToCountHistory() {
        var client=new DeepSeekClient("offline",1000) {
            @Override protected String sendCompletionPayload(String body,long timeoutMillis) {
                var payload=json.readTree(json.readTree(body).path("messages").get(1).path("content").asString());
                assertTrue(payload.path("currentAuthorMessage").path("messageIndex").isIntegralNumber());
                assertEquals(4,payload.path("currentAuthorMessage").path("messageIndex").asInt());
                assertEquals("你好",payload.path("currentAuthorMessage").path("content").asString());
                assertEquals("保留悬念",payload.path("memory").path("recent").get(3).path("message").path("content").asString());
                return provider(4,"你好");
            }
        };
        var decision=new DeepSeekCreativeTurnInterpreter(client).interpret(input());
        assertEquals(CreativeTurnDecision.Action.DISCUSS,decision.action());
        assertEquals(4,decision.evidence().get(0).messageIndex());
    }
    @Test void identicalWordsInAnOlderMessageStillCannotAuthorizeTheCurrentTurn() {
        var client=new DeepSeekClient("offline",1000) {
            @Override protected String sendCompletionPayload(String body,long timeoutMillis) { return provider(2,"你好"); }
        };
        var failure=assertThrows(ModelCallException.class,()->new DeepSeekCreativeTurnInterpreter(client).interpret(input()));
        assertEquals(ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE,failure.failureCode());
        assertEquals(ModelCallException.Stage.CREATIVE_DECISION,failure.stage());
    }
    @Test void correctIndexWithAQuoteTakenFromAnotherMessageIsStillRejected() {
        var client=new DeepSeekClient("offline",1000) {
            @Override protected String sendCompletionPayload(String body,long timeoutMillis) { return provider(4,"保留悬念"); }
        };
        var failure=assertThrows(ModelCallException.class,()->new DeepSeekCreativeTurnInterpreter(client).interpret(input()));
        assertEquals(ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE,failure.failureCode());
    }
}
