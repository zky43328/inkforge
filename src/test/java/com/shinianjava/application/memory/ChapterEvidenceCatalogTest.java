package com.shinianjava.application.memory;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ChapterEvidenceCatalogTest {
 Version source(String text){return new Version("work","chapter",1,"证据",text,"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);}
 String output(String ids){return "{\"schemaVersion\":\"chapter-digest-evidence-v1\",\"items\":[{\"kind\":\"END_STATE\",\"frame\":\"NARRATED\",\"text\":\"保留原文\",\"evidenceIds\":["+ids+"]}],\"story\":{\"characters\":[],\"facts\":[]}}";}
 @Test void selectedRepeatedSentenceKeepsItsActualOffset(){
  var s=source("🌟木匣未打开。\n木匣未打开。");var anchors=new ChapterEvidenceCatalog(s).segments();var last=anchors.get(anchors.size()-1);
  var digest=ChatChapterDigestGenerator.parseEvidence(s,List.of(),output("\""+last.id()+"\""),"fixed");
  var evidence=digest.items().get(0).evidence().get(0);assertEquals(last.start(),evidence.start());assertEquals(last.end(),evidence.end());assertEquals(last.text(),evidence.quote());assertTrue(digest.matches(s));
 }
 @Test void segmentationPreservesUnicodeAndBoundsEveryQuote(){
  var s=source("😀".repeat(600));var anchors=new ChapterEvidenceCatalog(s).segments();assertTrue(anchors.size()>1);
  assertEquals(s.content(),String.join("",anchors.stream().map(a->a.text()).toList()));
  for(var a:anchors){assertTrue(a.text().length()<=1000);assertFalse(Character.isLowSurrogate(a.text().charAt(0)));assertFalse(Character.isHighSurrogate(a.text().charAt(a.text().length()-1)));}
 }
 @Test void rejectsUnknownRepeatedAndForeignSourceIds(){
  var s=source("木匣未打开。");String id=new ChapterEvidenceCatalog(s).segments().get(0).id();
  assertThrows(IllegalArgumentException.class,()->ChatChapterDigestGenerator.parseEvidence(s,List.of(),output("\"unknown\""),"fixed"));
  assertThrows(IllegalArgumentException.class,()->ChatChapterDigestGenerator.parseEvidence(s,List.of(),output("\""+id+"\",\""+id+"\""),"fixed"));
  assertThrows(IllegalArgumentException.class,()->ChatChapterDigestGenerator.parseEvidence(source("木匣已打开。"),List.of(),output("\""+id+"\""),"fixed"));
 }
 @Test void refusesLiteralOrAbbreviatedQuotesOnTheNewWireProtocol(){
  var s=source("林岚读完密信后把实情告诉许照。");
  assertThrows(IllegalArgumentException.class,()->ChatChapterDigestGenerator.parseEvidence(s,List.of(),output("\"林岚读完...\""),"fixed"));
  String literal=output("\"x\"").replace("evidenceIds","quotes");
  assertThrows(IllegalArgumentException.class,()->ChatChapterDigestGenerator.parseEvidence(s,List.of(),literal,"fixed"));
 }
 @Test void multipleSegmentsBindExactEvidenceWithoutJoiningOrInventingText(){
  var s=source("林岚读信。许照得知实情。");var anchors=new ChapterEvidenceCatalog(s).segments();
  var digest=ChatChapterDigestGenerator.parseEvidence(s,List.of(),output("\""+anchors.get(0).id()+"\",\""+anchors.get(1).id()+"\""),"fixed");
  assertEquals(2,digest.items().get(0).evidence().size());assertTrue(digest.matches(s));
 }
}
