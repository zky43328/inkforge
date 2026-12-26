package com.shinianjava.application.memory;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.llm.*;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Checks that the guidance's examples actually fit the unchanged source/identity validator. */
class ObjectClueMemoryContractTest {
 private final JsonMapper json=new JsonMapper();
 private JsonNode example(String prompt,String tag){
  String start="<"+tag+">",end="</"+tag+">";
  int at=prompt.indexOf(start),to=prompt.indexOf(end);
  assertTrue(at>=0&&to>at,"Missing executable object guidance example: "+tag);
  return json.readTree(prompt.substring(at+start.length(),to).trim());
 }
 private Version source(String content){return new Version("work","chapter",1,"线索",""+content,"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);}
 @Test void independentObjectSurvivesAsSourcedOpenThreadWithoutAnInventedPerson(){
  var sample=example(BuiltinPrompt.CHAPTER_DIGEST.text(),"object-only-example");
  var source=source(sample.path("content").asString());
  var result=ChatChapterDigestGenerator.parseRetractions(source,List.of(),EvidenceWireFixtures.example(source,sample),"fixed",KnowledgeTransitionContext.empty(source));
  assertTrue(result.matches(source));assertTrue(result.story().characters().isEmpty());assertTrue(result.story().facts().isEmpty());
  assertEquals(ChapterDigest.Kind.OPEN_THREAD,result.items().get(0).kind());
  assertEquals(source.content(),result.items().get(0).evidence().get(0).quote());
 }
 @Test void explicitCustodyUsesPersonSubjectAndObjectValue(){
  var sample=example(BuiltinPrompt.CHAPTER_DIGEST.text(),"owned-object-example");
  var source=source(sample.path("content").asString());
  var result=ChatChapterDigestGenerator.parseRetractions(source,List.of(),EvidenceWireFixtures.example(source,sample),"fixed",KnowledgeTransitionContext.empty(source));
  assertTrue(result.matches(source));assertEquals(1,result.story().characters().size());
  assertEquals("林舟",result.story().characters().get(0).name());
  var fact=result.story().facts().get(0);assertEquals(result.story().characters().get(0).id(),fact.subject());
  assertNull(fact.target());assertNull(fact.holder());assertEquals("铜钥匙",fact.value());
 }
 @Test void undeclaredObjectStillFailsInOneAttemptWithoutRepairOrExtraCall()throws Exception{
  var model=mock(ModelClient.class);var source=source("桌上的木匣尚未打开。");
  String raw="""
   {"schemaVersion":"chapter-digest-v2","items":[],"story":{"characters":[],"facts":[{"kind":"STATE","subject":"new:box","predicate":"状态","target":null,"value":"未打开","frame":"NARRATED","holder":null,"time":"CURRENT","storyTime":null,"change":"SET","quotes":["桌上的木匣尚未打开。"]}]}}
   """;
  when(model.completeJson(anyString(),anyList(),eq(4096))).thenReturn(EvidenceWireFixtures.completion(source,raw));
  var failure=assertThrows(IllegalArgumentException.class,()->new ChatChapterDigestGenerator(model).generate(source));
  assertEquals("事实引用未声明或跨作品人物",failure.getMessage());
  verify(model,times(1)).completeJson(anyString(),anyList(),eq(4096));
 }
 @Test void correctionReceivesTheSameObjectBoundaryAndProducesTraceableCandidate()throws Exception{
  var sample=example(BuiltinPrompt.CHAPTER_DIGEST.text(),"object-only-example");var source=source(sample.path("content").asString());
  var previous=ChatChapterDigestGenerator.parseRetractions(source,List.of(),EvidenceWireFixtures.example(source,sample),"fixed",KnowledgeTransitionContext.empty(source));
  var model=mock(ModelClient.class);when(model.modelName()).thenReturn("fixed");
  when(model.completeJson(anyString(),anyList(),eq(4096))).thenAnswer(call->{
   var correctionExample=example(call.getArgument(0),"object-only-example");assertEquals(sample,correctionExample);
   return new ModelCompletion(EvidenceWireFixtures.example(source,sample),"stop",false);
  });
  var candidate=new ChatMemoryCorrectionGenerator(model).generate(source,previous,List.of(),"保留木匣未打开的线索，不给它虚构主人");
  assertTrue(candidate.matches(source));assertTrue(candidate.story().characters().isEmpty());
  assertEquals(ChapterDigest.Kind.OPEN_THREAD,candidate.items().get(0).kind());
  verify(model,times(1)).completeJson(anyString(),anyList(),eq(4096));
 }
}
