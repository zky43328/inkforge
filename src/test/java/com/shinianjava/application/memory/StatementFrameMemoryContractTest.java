package com.shinianjava.application.memory;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.memory.story.StoryDelta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StatementFrameMemoryContractTest {
 final JsonMapper json=new JsonMapper();
 private tools.jackson.databind.JsonNode sample(String tag){
  String prompt=BuiltinPrompt.CHAPTER_DIGEST.text(),start="<"+tag+">",end="</"+tag+">";
  int a=prompt.indexOf(start),b=prompt.indexOf(end);assertTrue(a>=0&&b>a,"Missing statement boundary example: "+tag);
  return json.readTree(prompt.substring(a+start.length(),b));
 }
 private Version source(String content){return new Version("work","chapter",1,"自述",content,"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);}
 @Test void statementAloneRemainsAnUtteranceWithoutInventedLieOrKnowledge(){
  var s=sample("unverified-statement-example");var source=source(s.path("content").asString());
  var digest=ChatChapterDigestGenerator.parseRetractions(source,List.of(),EvidenceWireFixtures.example(source,s),"fixed",KnowledgeTransitionContext.empty(source));
  assertTrue(digest.matches(source));assertTrue(digest.story().facts().isEmpty());
  assertEquals(com.shinianjava.memory.chapter.ChapterDigest.Frame.NARRATED,digest.items().get(0).frame());
  assertTrue(digest.items().get(0).text().contains("说"));
 }
 @Test void explicitLieUsesALegalFactKindAndLieFrame(){
  var s=sample("explicit-lie-example");var source=source(s.path("content").asString());
  var digest=ChatChapterDigestGenerator.parseRetractions(source,List.of(),EvidenceWireFixtures.example(source,s),"fixed",KnowledgeTransitionContext.empty(source));
  assertTrue(digest.matches(source));var fact=digest.story().facts().get(0);
  assertEquals(StoryDelta.Kind.EVENT,fact.kind());assertEquals(StoryDelta.Frame.LIE,fact.frame());
  assertEquals(fact.subject(),fact.holder());
 }
 @ParameterizedTest @ValueSource(strings={"LIE","DREAM","CHARACTER_BELIEF","UNCERTAIN","NARRATED"})
 void frameValuesRemainInvalidAsFactKinds(String kind){
  String raw="""
   {"schemaVersion":"chapter-digest-v2","items":[],"story":{"characters":[{"ref":"new:wen","name":"闻川","aliases":[],"quotes":["闻川说自己没有打开木匣。"]}],"facts":[{"kind":"KIND","subject":"new:wen","predicate":"自述","target":null,"value":"没有打开木匣","frame":"UNCERTAIN","holder":"new:wen","time":"CURRENT","storyTime":null,"change":"SET","quotes":["闻川说自己没有打开木匣。"]}]}}
   """;
  assertThrows(IllegalArgumentException.class,()->ChatChapterDigestGenerator.parse(source("闻川说自己没有打开木匣。"),List.of(),raw.replace("KIND",kind),"fixed"));
 }
}
