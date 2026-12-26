package com.shinianjava.application.memory;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.llm.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MemoryTurnInterpreterTest {
 final ModelClient model=mock(ModelClient.class);
 final List<ChatMessage> messages=List.of(new ChatMessage("user","第一章的城破只是梦，纠正这条记忆，不改正文"));
 MemoryTurnInterpreter.Input input(){return new MemoryTurnInterpreter.Input(messages,ConversationMemory.window(messages),new Library(1,List.of()).directory(),null);}
 @Test void permissionDecisionHasNoUserFacingReplyAndUsesOnlyCurrentEvidence() throws Exception {
  when(model.completeJson(anyString(),anyList(),eq(1024))).thenReturn(new ModelCompletion("{\"action\":\"PROPOSE\",\"chapterPosition\":1,\"correctionId\":null,\"quote\":\"纠正这条记忆，不改正文\"}","stop",false));
  var d=new ChatMemoryTurnInterpreter(model).interpret(input());assertEquals(MemoryTurnInterpreter.Action.PROPOSE,d.action());assertEquals(1,d.chapterPosition());
 }
 @Test void malformedEvidenceOrUnboundConfirmationCannotAuthorizeMemoryWrites() throws Exception {
  for(String raw:List.of("{}","null","{} {}",
   "{\"action\":\"CONFIRM\",\"chapterPosition\":null,\"correctionId\":\"other\",\"quote\":\"纠正\"}",
   "{\"action\":\"PROPOSE\",\"chapterPosition\":1,\"correctionId\":null,\"quote\":\"作者没说过\"}",
   "{\"action\":\"PROPOSE\",\"chapterPosition\":1,\"correctionId\":null,\"quote\":\"纠正\",\"reply\":\"已修改\"}",
   "{\"action\":\"PROPOSE\",\"action\":\"CONFIRM\",\"chapterPosition\":1,\"correctionId\":null,\"quote\":\"纠正\"}")){
   when(model.completeJson(anyString(),anyList(),eq(1024))).thenReturn(new ModelCompletion(raw,"stop",false));
   assertThrows(ModelCallException.class,()->new ChatMemoryTurnInterpreter(model).interpret(input()),raw);
  }
 }
}
