package com.shinianjava.agent.routing.studio;

import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class DeepSeekStudioIntentInterpreterTest {
    final DeepSeekClient client=mock(DeepSeekClient.class);
    final DeepSeekStudioIntentInterpreter interpreter=new DeepSeekStudioIntentInterpreter(client);
    final StudioIntentInterpreter.Input input=new StudioIntentInterpreter.Input(List.of(new ChatMessage("user","选知乎女频")),null,null);
    void output(String text)throws Exception{when(client.completeJson(anyString(),anyList(),eq(1024))).thenReturn(new ModelCompletion(text,"stop",false));}
    @Test void routesDomainOnlyWithoutSupplyingAnyAcceptanceOrVersionFields()throws Exception{
        output("{\"route\":\"PLATFORM_SELECTION\",\"quote\":\"知乎女频\",\"reply\":null}");
        assertEquals(StudioIntentInterpreter.Route.PLATFORM_SELECTION,interpreter.interpret(input).route());
        verify(client,times(1)).completeJson(anyString(),anyList(),eq(1024));verifyNoMoreInteractions(client);
    }
    @Test void permitsAReadOnlyClarifyingReply()throws Exception{
        output("{\"route\":\"CHAT\",\"quote\":\"选知乎女频\",\"reply\":\"希望先讨论哪个部分？\"}");
        assertEquals("希望先讨论哪个部分？",interpreter.interpret(input).reply());
    }
    @ParameterizedTest @ValueSource(strings={"{}","null","[]","{} {}",
        "{\"route\":\"OUTLINE_REVIEW\",\"quote\":\"不存在的证据\",\"reply\":null}",
        "{\"route\":\"PLATFORM_SELECTION\",\"quote\":\"知乎女频\",\"reply\":\"已保存\"}",
        "{\"route\":\"CHAT\",\"quote\":\"知乎女频\",\"reply\":null}",
        "{\"route\":\"ADOPT\",\"quote\":\"知乎女频\",\"reply\":null}",
        "{\"route\":\"CHAT\",\"quote\":\"\",\"reply\":\"说点什么\"}",
        "{\"route\":\"CHAT\",\"quote\":\"知乎女频\",\"reply\":\"好\",\"accept\":true}",
        "{\"route\":\"CHAT\",\"route\":\"OUTLINE_REVIEW\",\"quote\":\"知乎女频\",\"reply\":null}"})
    void rejectsMalformedOrUnsupportedRoutingBeforeAnyDomainOperation(String text)throws Exception{
        output(text);assertThrows(ModelCallException.class,()->interpreter.interpret(input));
    }
    @Test void truncationIsNotAUsableRoute()throws Exception{
        when(client.completeJson(anyString(),anyList(),eq(1024))).thenReturn(new ModelCompletion("{}","length",false));
        assertEquals(ModelCallException.FailureCode.OUTPUT_TRUNCATED,assertThrows(ModelCallException.class,()->interpreter.interpret(input)).failureCode());
    }
    @Test void oversizedInputDoesNotCallTheProvider(){
        var large=new StudioIntentInterpreter.Input(List.of(new ChatMessage("user","a".repeat(131073))),null,null);
        assertThrows(ModelCallException.class,()->interpreter.interpret(large));verifyNoInteractions(client);
    }
    @ParameterizedTest @ValueSource(strings={"json","fields","action","evidence","reply"})
    void failuresIdentifyTheRoutingStageWithoutEchoingModelOutput(String kind)throws Exception{
        String value=switch(kind){
            case "json" -> "```json\n{\"route\":\"CHAPTER\"}\n```";
            case "fields" -> "{\"route\":\"CHAPTER\"}";
            case "action" -> "{\"route\":\"CONTINUE_CHAPTER\",\"quote\":\"知乎女频\",\"reply\":null}";
            case "evidence" -> "{\"route\":\"CHAPTER\",\"quote\":\"PRIVATE_NOT_AUTHOR\",\"reply\":null}";
            default -> "{\"route\":\"CHAPTER\",\"quote\":\"知乎女频\",\"reply\":\"PRIVATE_REPLY\"}";
        };
        output(value);
        var failure=assertThrows(ModelCallException.class,()->interpreter.interpret(input));
        assertEquals(ModelCallException.Stage.STUDIO_ROUTING,failure.stage());
        assertEquals(switch(kind){
            case "json" -> ModelCallException.FailureCode.INVALID_DECISION_JSON;
            case "fields" -> ModelCallException.FailureCode.INVALID_DECISION_FIELDS;
            case "action" -> ModelCallException.FailureCode.INVALID_DECISION_ACTION;
            case "evidence" -> ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE;
            default -> ModelCallException.FailureCode.INVALID_DECISION_REPLY;
        },failure.failureCode());
        assertFalse(failure.getMessage().contains("PRIVATE"));
        verify(client,times(1)).completeJson(anyString(),anyList(),eq(1024));
    }
    @Test void validChapterRouteUsesJsonPortAndStillGrantsNoExecutionPermission()throws Exception{
        output("{\"route\":\"CHAPTER\",\"quote\":\"知乎女频\",\"reply\":null}");
        assertEquals(StudioIntentInterpreter.Route.CHAPTER,interpreter.interpret(input).route());
        verify(client,times(1)).completeJson(anyString(),anyList(),eq(1024));verifyNoMoreInteractions(client);
    }
}
