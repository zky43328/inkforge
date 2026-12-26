package com.shinianjava.application.memory;
import com.shinianjava.llm.*;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MemoryCorrectionGeneratorTest {
 @Test void correctionReceivesOnlyBoundOriginalOldDigestAndAuthorNoteAndRejectsInventedEvidence() throws Exception {
  var model=mock(ModelClient.class);var s=new Version("work","chapter",1,"梦","她梦见城破，醒来城门完好。","GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);
  var e=new ChapterDigest.Evidence(0,5,"她梦见城破");
  var old=new ChapterDigest("work","chapter",1,s.basis(),ChapterDigest.hash(s),ChapterDigest.PROTOCOL,"fixed",List.of(new ChapterDigest.Item(ChapterDigest.Kind.EVENT,ChapterDigest.Frame.NARRATED,"城破了",List.of(e))),new com.shinianjava.memory.story.StoryDelta(List.of(),List.of()));
  when(model.modelName()).thenReturn("fixed");
  when(model.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(call->{
   String input=call.getArgument(1).toString();assertTrue(input.contains("只是梦"));assertTrue(input.contains(s.content()));assertTrue(input.contains("城破了"));
   return EvidenceWireFixtures.completion(s,"{\"schemaVersion\":\"chapter-digest-v2\",\"items\":[{\"kind\":\"EVENT\",\"frame\":\"DREAM\",\"text\":\"城破只是梦\",\"quotes\":[\"她梦见城破\"]}],\"story\":{\"characters\":[],\"facts\":[]}}");
  });
  var result=new ChatMemoryCorrectionGenerator(model).generate(s,old,List.of(),"城破只是梦，不改正文");
  assertEquals(ChapterDigest.Frame.DREAM,result.items().get(0).frame());assertTrue(result.matches(s));
  when(model.completeJson(anyString(),anyList(),eq(4096))).thenReturn(new ModelCompletion("{\"schemaVersion\":\"chapter-digest-v2\",\"items\":[{\"kind\":\"EVENT\",\"frame\":\"DREAM\",\"text\":\"城破只是梦\",\"quotes\":[\"原文没有\"]}],\"story\":{\"characters\":[],\"facts\":[]}}","stop",false));
  assertThrows(IllegalArgumentException.class,()->new ChatMemoryCorrectionGenerator(model).generate(s,old,List.of(),"只是梦"));
 }
}
