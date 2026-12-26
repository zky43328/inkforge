package com.shinianjava.application.memory;
import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ChatChapterDigestGeneratorTest {
 private final ModelClient client=mock(ModelClient.class);
 private final ChatChapterDigestGenerator generator=new ChatChapterDigestGenerator(client);
 private final Version source=new Version("work","chapter",1,"梦","🌟她梦见城门陷落，醒后城门依旧完好。","GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);
 private static final String GOOD="""
 {"schemaVersion":"chapter-digest-v2","items":[{"kind":"EVENT","frame":"DREAM","text":"她梦见城门失守，并非已发生的事实","quotes":["她梦见城门陷落"]}],"story":{"characters":[],"facts":[]}}
 """;
 @Test void bindsSourceAndOffsetsWithoutSendingOtherMaterial() throws Exception {
  when(client.modelName()).thenReturn("fixed");
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(call->{
   List<ChatMessage> messages=call.getArgument(1);
   assertEquals(1,messages.size());
   var payload=new tools.jackson.databind.ObjectMapper().readTree(messages.get(0).content());
   assertEquals(source.content(),payload.path("content").asString());assertEquals(6,payload.size());
   assertTrue(payload.path("priorKnowledge").isEmpty());
   assertTrue(payload.path("evidenceSegments").isArray());
   return EvidenceWireFixtures.completion(source,GOOD);
  });
  var result=generator.generate(source);assertTrue(result.matches(source));
  assertEquals(ChapterDigest.Frame.DREAM,result.items().get(0).frame());
  assertEquals(0,result.items().get(0).evidence().get(0).start());assertEquals("fixed",result.model());
 }
 @ParameterizedTest @ValueSource(strings={"{}","null","[]","{} {}",
  "{\"schemaVersion\":\"chapter-digest-v1\",\"schemaVersion\":\"chapter-digest-v1\",\"items\":[]}",
  "{\"schemaVersion\":\"chapter-digest-v1\",\"items\":[{\"kind\":\"EVENT\",\"frame\":\"NARRATED\",\"text\":\"伪造\",\"quotes\":[\"原文没有\"]}]}"})
 void refusesInvalidOrFabricatedOutput(String raw) throws Exception {
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(new ModelCompletion(raw,"stop",false));
  assertThrows(Exception.class,()->generator.generate(source));
 }
 @Test void applicationAssignsNewIdentityAndRejectsForeignReferences() throws Exception {
  String raw="""
   {"schemaVersion":"chapter-digest-v2","items":[],"story":{"characters":[{"ref":"new:one","name":"她","aliases":[],"quotes":["她梦见城门陷落"]}],"facts":[]}}
   """;
  when(client.modelName()).thenReturn("fixed");
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(EvidenceWireFixtures.completion(source,raw));
  var digest=generator.generate(source);assertTrue(digest.matches(source));
  String id=digest.story().characters().get(0).id();assertDoesNotThrow(()->java.util.UUID.fromString(id));
  assertEquals(id,generator.generate(source).story().characters().get(0).id());
  var other=new Version("other",source.chapterId(),1,source.title(),source.content(),"GENERATE",null,null,"chat",0,source.basis(),null);
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(EvidenceWireFixtures.completion(other,raw));
  assertNotEquals(id,generator.generate(other).story().characters().get(0).id());
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(EvidenceWireFixtures.completion(source,raw.replace("new:one",id)));
  assertThrows(IllegalArgumentException.class,()->generator.generate(source));
 }
 @Test void renamedCharacterKeepsKnownIdentityWithoutSendingOldFacts() throws Exception {
  String id="00000000-0000-0000-0000-000000000001";
  var catalog=List.of(new com.shinianjava.memory.story.StoryIdentityCatalog.Identity(id,"旧名",List.of("旧称")));
  when(client.modelName()).thenReturn("fixed");
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(EvidenceWireFixtures.completion(source,"""
   {"schemaVersion":"chapter-digest-v2","items":[],"story":{"characters":[{"ref":"00000000-0000-0000-0000-000000000001","name":"新名","aliases":["旧名"],"quotes":["她梦见城门陷落"]}],"facts":[{"kind":"ATTRIBUTE","subject":"00000000-0000-0000-0000-000000000001","predicate":"性别","target":null,"value":"女性","frame":"NARRATED","holder":null,"time":"CURRENT","storyTime":null,"change":"SET","quotes":["她梦见城门陷落"]}]}}
   """));
  var digest=generator.generate(source,catalog);assertEquals(id,digest.story().characters().get(0).id());assertEquals(id,digest.story().facts().get(0).subject());
 }
 @Test void v2StillRejectsFabricatedQuotesAndExtraFields() throws Exception {
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(new ModelCompletion(GOOD.replace("她梦见城门陷落","不存在的原句"),"stop",false));
  assertThrows(IllegalArgumentException.class,()->generator.generate(source));
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(new ModelCompletion(GOOD.replace("\"facts\":[]","\"facts\":[],\"extra\":true"),"stop",false));
  assertThrows(IllegalArgumentException.class,()->generator.generate(source));
 }
 @Test void refusesTruncatedOutput() throws Exception {
  when(client.completeJson(anyString(),anyList(),eq(4096))).thenReturn(new ModelCompletion(GOOD,"length",false));
  assertThrows(ModelCallException.class,()->generator.generate(source));
 }
}
