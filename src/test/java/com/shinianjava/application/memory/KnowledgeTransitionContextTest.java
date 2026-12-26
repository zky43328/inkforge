package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class KnowledgeTransitionContextTest {
 static final String A="00000000-0000-0000-0000-000000000001";
 Version source(String chapter,List<Ref> refs){return new Version("work",chapter,1,"认知",chapter.equals("first")?"许照以为援军明早就到。":"许照得知援军明早不会到。","GENERATE",null,null,"chat",0,new Basis(1,0,1,refs),null);}
 final Version old=source("first",List.of()),next=source("second",List.of(new Ref("first",1)));
 ChapterDigest.Evidence evidence(Version s){return new ChapterDigest.Evidence(0,s.content().length(),s.content());}
 StoryDelta.Fact fact(Version s,String predicate,String value,StoryDelta.Frame frame,StoryDelta.Change change){return new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,A,predicate,null,value,frame,A,StoryDelta.Time.CURRENT,null,List.of(evidence(s)),change);}
 ChapterDigest digest(Version s,List<StoryDelta.Fact> facts){return new ChapterDigest(s.workId(),s.chapterId(),1,s.basis(),ChapterDigest.hash(s),ChapterDigest.PROTOCOL,"fixed",List.of(),new StoryDelta(List.of(new StoryDelta.Character(A,"许照",List.of(),List.of(evidence(s)))),facts));}
 Library library(){return new Library(2,List.of(new Document("work","first",1,1,null,List.of(old)),new Document("work","second",2,1,null,List.of(next))));}
 ChapterDigestView view(List<StoryDelta.Fact> facts){return new ChapterDigestView("work",2,List.of(new ChapterDigestView.Entry(new Ref("first",1),1,"SUCCEEDED",1,null,digest(old,facts))));}
 KnowledgeTransitionContext context(){return KnowledgeTransitionContext.before(next,library(),view(List.of(fact(old,"误信","援军明早到",StoryDelta.Frame.CHARACTER_BELIEF,StoryDelta.Change.SET))));}
 @Test void onlyValidEarlierKnowledgeIsAvailableAndNoOriginalQuotesAreExposed(){
  var c=context();assertEquals(1,c.entries().size());assertEquals("误信",c.entries().get(0).predicate());
  assertFalse(new tools.jackson.databind.ObjectMapper().writeValueAsString(c.entries()).contains("evidence"));
  assertTrue(KnowledgeTransitionContext.before(old,library(),view(List.of())).entries().isEmpty());
 }
 @Test void exactRetractionIsAcceptedAndNewPredicateDoesNotPreventRemovingOldBelief(){
  var d=digest(next,List.of(fact(next,"误信","援军明早到",StoryDelta.Frame.CHARACTER_BELIEF,StoryDelta.Change.REMOVE),fact(next,"获知真相","明早不会到",StoryDelta.Frame.NARRATED,StoryDelta.Change.SET)));
  assertDoesNotThrow(()->context().validate(next,d));
 }
 @Test void unknownOrChangedRemovalCannotDeleteUnrelatedKnowledge(){
  for(String value:List.of("其他秘密","已遗忘"))assertThrows(IllegalArgumentException.class,()->context().validate(next,digest(next,List.of(fact(next,"误信",value,StoryDelta.Frame.CHARACTER_BELIEF,StoryDelta.Change.REMOVE)))));
 }
 @Test void sourceAndPrefixMustMatchAndAmbiguousRetractionFailsClosed(){
  assertThrows(IllegalArgumentException.class,()->context().validate(old,digest(old,List.of())));
  assertThrows(IllegalArgumentException.class,()->KnowledgeTransitionContext.before(next,library(),new ChapterDigestView("work",2,List.of())));
  var two=KnowledgeTransitionContext.before(next,library(),view(List.of(fact(old,"误信","援军明早到",StoryDelta.Frame.CHARACTER_BELIEF,StoryDelta.Change.SET),fact(old,"误信","援军三日不到",StoryDelta.Frame.NARRATED,StoryDelta.Change.SET))));
  assertThrows(IllegalArgumentException.class,()->two.validate(next,digest(next,List.of(fact(next,"误信","援军明早到",StoryDelta.Frame.CHARACTER_BELIEF,StoryDelta.Change.REMOVE)))));
 }
 @Test void omissionAndOtherKnowledgeDoNotImplyRetraction(){
  assertDoesNotThrow(()->context().validate(next,digest(next,List.of())));
  assertDoesNotThrow(()->context().validate(next,digest(next,List.of(fact(next,"知道城门","城门完好",StoryDelta.Frame.NARRATED,StoryDelta.Change.SET)))));
 }
 @Test void oversizedCatalogIsRejectedRatherThanSilentlyDroppingOlderBeliefs(){
  var row=context().entries().get(0);var rows=new ArrayList<KnowledgeTransitionContext.Entry>();
  for(int i=0;i<65;i++)rows.add(new KnowledgeTransitionContext.Entry(row.source(),row.sourceHash(),row.subject(),"主题"+i,row.target(),row.value(),row.frame(),row.holder(),row.time(),row.storyTime()));
  assertThrows(IllegalArgumentException.class,()->new KnowledgeTransitionContext(next.workId(),next.chapterId(),next.version(),ChapterDigest.hash(next),rows));
 }
}
