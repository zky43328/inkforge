package com.shinianjava.application.memory;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class ChatConversationDigestGeneratorTest {
 private final ModelClient model=mock(ModelClient.class);
 private final List<ChatMessage> source=List.of(new ChatMessage("user","含蓄但不要冷淡"),new ChatMessage("assistant","建议牵手"),new ChatMessage("user","当前不在摘要内"));
 private final String valid="""
 {"schemaVersion":"conversation-digest-v1","items":[{"kind":"AUTHOR_FEEDBACK","text":"含蓄但保持温度","evidence":[{"messageIndex":0,"quote":"不要冷淡"}]}]}
 """;
 private ChatConversationDigestGenerator generator(String raw,String finish) throws Exception {
  when(model.modelName()).thenReturn("offline");
  when(model.completeJson(anyString(),anyList(),eq(2048))).thenAnswer(inv->{
   assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
   var payload=inv.<List<ChatMessage>>getArgument(1).get(0).content();
   assertFalse(payload.contains("当前不在摘要内"));assertTrue(payload.contains("messageIndex"));
   return new ModelCompletion(raw,finish,false);
  });return new ChatConversationDigestGenerator(model);
 }
 @Test void onlyOriginalSegmentIsSentAndMetadataComesFromTheApplication() throws Exception {
  var digest=generator(valid,"stop").generate("work","chat",source,0,2);
  assertTrue(digest.matches(source));assertEquals("offline",digest.model());assertEquals(2,digest.throughIndex());
 }
 @Test void malformedDuplicateTrailingOrUnverifiableEvidenceIsRejected() throws Exception {
  for(String raw:List.of("```json\n"+valid+"\n```",valid+"{}",valid.replace("不要冷淡","杜撰原话"),valid.replace("messageIndex\":0","messageIndex\":1"),valid.replace("\"schemaVersion\":","\"schemaVersion\":\"extra\",\"schemaVersion\":"))) {
   assertThrows(Exception.class,()->generator(raw,"stop").generate("work","chat",source,0,2));
  }
 }
 @Test void truncationCannotAdvanceCoverage() throws Exception {
  assertThrows(ModelCallException.class,()->generator(valid,"length").generate("work","chat",source,0,2));
 }
 @Test void emptySummaryIsAllowedWithoutInventingMeaning() throws Exception {
  var digest=generator("{\"schemaVersion\":\"conversation-digest-v1\",\"items\":[]}","stop").generate("work","chat",source,0,2);
  assertTrue(digest.items().isEmpty());assertTrue(digest.matches(source));
 }
}
