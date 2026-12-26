package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class MemoryCorrectionReviewTest {
 ChapterDigest digest(ChapterDigest.Frame frame,String text){return new ChapterDigest("w","c",1,new Basis(1,0,1,List.of()),"a".repeat(64),ChapterDigest.PROTOCOL,"fixed",List.of(new ChapterDigest.Item(ChapterDigest.Kind.EVENT,frame,text,List.of(new ChapterDigest.Evidence(0,5,"她梦见城破")))),new StoryDelta(List.of(),List.of()));}
 @Test void completeBeforeAfterWithSourceAndConfirmation(){var a=digest(ChapterDigest.Frame.NARRATED,"城破了");var b=digest(ChapterDigest.Frame.DREAM,"城破只是梦");var text=MemoryCorrectionReview.render(1,1,a,b);assertTrue(text.contains("城破了"));assertTrue(text.contains("城破只是梦"));assertTrue(text.contains("她梦见城破"));assertTrue(text.contains("梦境"));assertTrue(text.contains("明确确认或拒绝"));}
 @Test void noOpRejectedRatherThanMisleadingConfirmation(){var a=digest(ChapterDigest.Frame.DREAM,"梦境");assertThrows(IllegalArgumentException.class,()->MemoryCorrectionReview.render(1,1,a,a));}
 @Test void reorderedEventsAreVisibleRatherThanTreatedAsNoChange(){
  var a=digest(ChapterDigest.Frame.NARRATED,"先开门");var other=new ChapterDigest.Item(ChapterDigest.Kind.EVENT,ChapterDigest.Frame.NARRATED,"后送信",a.items().get(0).evidence());
  var before=new ChapterDigest(a.workId(),a.chapterId(),1,a.basis(),a.sourceHash(),a.protocol(),a.model(),List.of(a.items().get(0),other),a.story());
  var after=new ChapterDigest(a.workId(),a.chapterId(),1,a.basis(),a.sourceHash(),a.protocol(),a.model(),List.of(other,a.items().get(0)),a.story());
  var text=MemoryCorrectionReview.render(1,1,before,after);assertTrue(text.contains("第1项"));assertTrue(text.contains("第2项"));assertTrue(text.contains("先开门"));assertTrue(text.contains("后送信"));
 }
 @Test void budgetRejectsInsteadOfTruncatingChanges(){var a=digest(ChapterDigest.Frame.DREAM,"梦境");var items=new ArrayList<ChapterDigest.Item>();for(int i=0;i<9;i++)items.add(new ChapterDigest.Item(ChapterDigest.Kind.EVENT,ChapterDigest.Frame.DREAM,"变化"+i,a.items().get(0).evidence()));var b=new ChapterDigest(a.workId(),a.chapterId(),1,a.basis(),a.sourceHash(),a.protocol(),a.model(),items,a.story());assertThrows(IllegalArgumentException.class,()->MemoryCorrectionReview.render(1,1,a,b));}
}
