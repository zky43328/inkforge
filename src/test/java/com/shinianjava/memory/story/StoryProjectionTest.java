package com.shinianjava.memory.story;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class StoryProjectionTest {
 static final String A="00000000-0000-0000-0000-000000000001",B="00000000-0000-0000-0000-000000000002";
 final Version v=new Version("w","c",1,"城门","甲把钥匙交给乙。甲谎称城已陷落。乙梦见大火。", "GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);
 ChapterDigest.Evidence evidence(){return new ChapterDigest.Evidence(0,8,"甲把钥匙交给乙。");}
 StoryDelta.Fact fact(StoryDelta.Kind kind,StoryDelta.Frame frame,String holder,StoryDelta.Time time,String value){
  return new StoryDelta.Fact(kind,A,"钥匙",B,value,frame,holder,time,"昨夜",List.of(evidence()));
 }
 StoryDelta delta(List<StoryDelta.Fact> facts){return new StoryDelta(List.of(
  new StoryDelta.Character(A,"甲",List.of(),List.of(evidence())),new StoryDelta.Character(B,"乙",List.of(),List.of(evidence()))),facts);}
 ChapterDigestView view(StoryDelta delta){var digest=new ChapterDigest("w","c",1,v.basis(),ChapterDigest.hash(v),ChapterDigest.PROTOCOL,"fixed",List.of(),delta);
  return new ChapterDigestView("w",1,List.of(new ChapterDigestView.Entry(new Ref("c",1),1,"SUCCEEDED",1,null,digest)));}
 @Test void beliefsDreamsAndLiesDoNotBecomeWorldFactsOrOthersKnowledge(){
  var state=StoryProjection.build("w",1,List.of(v),view(delta(List.of(
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,"乙持有"),
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.DREAM,B,StoryDelta.Time.CURRENT,"城破"),
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.LIE,A,StoryDelta.Time.CURRENT,"失火"),
   fact(StoryDelta.Kind.KNOWLEDGE,StoryDelta.Frame.CHARACTER_BELIEF,A,StoryDelta.Time.CURRENT,"乙持有")))));
  assertEquals(1,state.current().size());assertEquals(1,state.forCharacter(A).knowledge().size());
  assertTrue(state.forCharacter(B).knowledge().isEmpty());assertEquals(3,state.perspectives().size());
  assertFalse(new tools.jackson.databind.ObjectMapper().writeValueAsString(state.forCharacter(A)).contains("evidence"),"角色视图不能携带可能包含旁白秘密的原文引文");
 }
 @Test void flashbackDoesNotOverwriteCurrentStateAndConflictingSameChapterIsExplicit(){
  var state=StoryProjection.build("w",1,List.of(v),view(delta(List.of(
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,"乙持有"),
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.PAST,"甲持有")))));
  assertEquals("乙持有",state.current().get(0).fact().value());
  var conflict=StoryProjection.build("w",1,List.of(v),view(delta(List.of(
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,"乙持有"),
   fact(StoryDelta.Kind.STATE,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,"甲持有")))));
  assertTrue(conflict.current().isEmpty());assertFalse(conflict.conflicts().isEmpty());assertEquals("CONFLICT",conflict.availability());
 }
 @Test void incompleteOrLegacyMemoryNeverClaimsACompleteProjection(){
  var empty=StoryProjection.build("w",1,List.of(v),new ChapterDigestView("w",1,List.of()));
  assertEquals("PARTIAL",empty.availability());assertEquals(List.of(new Ref("c",1)),empty.missing());assertTrue(empty.current().isEmpty());
 }
 @Test void rejectsUnknownEntityAndWrongQuote(){
  assertThrows(IllegalArgumentException.class,()->delta(List.of(new StoryDelta.Fact(StoryDelta.Kind.STATE,"other","key",null,"x",StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,null,List.of(evidence())))));
  var wrong=new StoryDelta(List.of(new StoryDelta.Character(A,"甲",List.of(),List.of(new ChapterDigest.Evidence(0,2,"不在")))),List.of());
  assertFalse(wrong.matches(v));
 } @Test void aliasChangePreservesIdentityAndOmittedFieldsDoNotClearState(){
  var first=view(delta(List.of(fact(StoryDelta.Kind.STATE,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,"乙持有"))));
  var next=new Version("w","d",1,"改名",v.content(),"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of(new Ref("c",1))),null);
  var update=new StoryDelta(List.of(new StoryDelta.Character(A,"新甲",List.of("甲"),List.of(evidence()))),List.of());
  var digest=new ChapterDigest("w","d",1,next.basis(),ChapterDigest.hash(next),ChapterDigest.PROTOCOL,"fixed",List.of(),update);
  var all=new ChapterDigestView("w",2,List.of(first.chapters().get(0),new ChapterDigestView.Entry(new Ref("d",1),2,"SUCCEEDED",1,null,digest)));
  var state=StoryProjection.build("w",2,List.of(v,next),all);
  assertEquals("新甲",state.characters().get(0).name());assertEquals(A,state.characters().get(0).id());assertTrue(state.characters().get(0).aliases().contains("甲"));
  assertEquals("乙持有",state.current().get(0).fact().value());
  assertFalse(new tools.jackson.databind.ObjectMapper().writeValueAsString(state.forCharacter(A)).contains("新甲"),"角色知识视图不能附带作者侧秘密身份目录");
 }
 @Test void missingFirstChapterDoesNotPromoteLaterValidDelta(){
  var next=new Version("w","d",1,"后章",v.content(),"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of(new Ref("c",1))),null);
  var later=new ChapterDigest("w","d",1,next.basis(),ChapterDigest.hash(next),ChapterDigest.PROTOCOL,"fixed",List.of(),delta(List.of()));
  var state=StoryProjection.build("w",2,List.of(v,next),new ChapterDigestView("w",2,List.of(new ChapterDigestView.Entry(new Ref("d",1),2,"SUCCEEDED",1,null,later))));
  assertTrue(state.characters().isEmpty());assertEquals(2,state.missing().size());assertTrue(state.covered().isEmpty());
 }
 @Test void legacyDigestStillDeserializesButHasNoStructuredProjection(){
  var legacy=new ChapterDigest("w","c",1,v.basis(),ChapterDigest.hash(v),ChapterDigest.LEGACY_PROTOCOL,"fixed",List.of());
  var json=new tools.jackson.databind.ObjectMapper();var restored=json.readValue(json.writeValueAsString(legacy).replace(",\"story\":null",""),ChapterDigest.class);
  assertTrue(restored.matches(v));assertNull(restored.story());
  var state=StoryProjection.build("w",1,List.of(v),new ChapterDigestView("w",1,List.of(new ChapterDigestView.Entry(new Ref("c",1),1,"SUCCEEDED",1,null,restored))));
  assertEquals("PARTIAL",state.availability());
 }
 @Test void timelineRetainsStoryTimeRatherThanSortingByPublicationAndThreadsResolveExplicitly(){
  var first=delta(List.of(fact(StoryDelta.Kind.EVENT,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.PAST,"守城"),
   fact(StoryDelta.Kind.FORESHADOW,StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,"OPEN")));
  var state=StoryProjection.build("w",1,List.of(v),view(first));
  assertEquals("昨夜",state.timeline().get(0).fact().storyTime());assertEquals("OPEN",state.threads().get(0).fact().value());assertTrue(state.current().isEmpty());
 }
 @Test void sameNamedCharactersAndDirectedRelationsAreDistinct(){
  var people=List.of(new StoryDelta.Character(A,"同名",List.of(),List.of(evidence())),new StoryDelta.Character(B,"同名",List.of(),List.of(evidence())));
  var forward=new StoryDelta.Fact(StoryDelta.Kind.RELATION,A,"信任",B,"信任",StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,null,List.of(evidence()));
  var reverse=new StoryDelta.Fact(StoryDelta.Kind.RELATION,B,"信任",A,"怀疑",StoryDelta.Frame.NARRATED,null,StoryDelta.Time.CURRENT,null,List.of(evidence()));
  var state=StoryProjection.build("w",1,List.of(v),view(new StoryDelta(people,List.of(forward,reverse))));
  assertEquals(2,state.characters().size());assertEquals(2,state.current().size());
  assertNotEquals(state.current().get(0).fact().subject(),state.current().get(1).fact().subject());
 }
 @Test void explicitRetractionAndReplacementInSameChapterKeepNewKnowledgeRegardlessOfArrayOrder(){
  var first=view(delta(List.of(fact(StoryDelta.Kind.KNOWLEDGE,StoryDelta.Frame.CHARACTER_BELIEF,A,StoryDelta.Time.CURRENT,"明早到达"))));
  var next=new Version("w","d",1,"真相",v.content(),"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of(new Ref("c",1))),null);
  var remove=new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,A,"钥匙",B,"明早到达",StoryDelta.Frame.CHARACTER_BELIEF,A,StoryDelta.Time.CURRENT,null,List.of(evidence()),StoryDelta.Change.REMOVE);
  var replacement=fact(StoryDelta.Kind.KNOWLEDGE,StoryDelta.Frame.CHARACTER_BELIEF,A,StoryDelta.Time.CURRENT,"三日内不到");
  for(var changes:List.of(List.of(remove,replacement),List.of(replacement,remove))){
   var digest=new ChapterDigest("w","d",1,next.basis(),ChapterDigest.hash(next),ChapterDigest.PROTOCOL,"fixed",List.of(),delta(changes));
   var state=StoryProjection.build("w",2,List.of(v,next),new ChapterDigestView("w",2,List.of(first.chapters().get(0),new ChapterDigestView.Entry(new Ref("d",1),2,"SUCCEEDED",1,null,digest))));
   assertEquals("READY",state.availability());assertEquals(1,state.forCharacter(A).knowledge().size());
   assertEquals("三日内不到",state.forCharacter(A).knowledge().get(0).value());
  }
 }
 @Test void explicitForgettingRemovesPriorBeliefAcrossFrames(){
  var first=view(delta(List.of(fact(StoryDelta.Kind.KNOWLEDGE,StoryDelta.Frame.CHARACTER_BELIEF,A,StoryDelta.Time.CURRENT,"乙持有"))));
  var next=new Version("w","d",1,"遗忘",v.content(),"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of(new Ref("c",1))),null);
  var forget=new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,A,"钥匙",B,"已遗忘",StoryDelta.Frame.NARRATED,A,StoryDelta.Time.CURRENT,null,List.of(evidence()),StoryDelta.Change.REMOVE);
  var digest=new ChapterDigest("w","d",1,next.basis(),ChapterDigest.hash(next),ChapterDigest.PROTOCOL,"fixed",List.of(),delta(List.of(forget)));
  var state=StoryProjection.build("w",2,List.of(v,next),new ChapterDigestView("w",2,List.of(first.chapters().get(0),new ChapterDigestView.Entry(new Ref("d",1),2,"SUCCEEDED",1,null,digest))));
  assertTrue(state.forCharacter(A).knowledge().isEmpty());
 }

}
