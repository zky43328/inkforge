package com.shinianjava.memory.chapter;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class ChapterDigestTest {
 Version source(String content,int version){return new Version("work","chapter",version,"钥匙",content,"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);}
 @Test void exactSourceAndUnicodeLocationsMustMatch(){
  var v=source("她梦见🌙钥匙落海。醒来时钥匙仍在手中。",1);String quote="钥匙仍在手中";int start=v.content().indexOf(quote);
  var d=new ChapterDigest("work","chapter",1,v.basis(),ChapterDigest.hash(v),ChapterDigest.PROTOCOL,"offline",
   List.of(new ChapterDigest.Item(ChapterDigest.Kind.END_STATE,ChapterDigest.Frame.NARRATED,"钥匙仍在手中",List.of(new ChapterDigest.Evidence(start,start+quote.length(),quote)))));
  assertTrue(d.matches(v));assertFalse(d.matches(source("钥匙真的落海了。",1)));assertFalse(d.matches(source(v.content(),2)));
 }
 @Test void fabricatedOrWrongPositionQuotesCannotBecomeMemory(){
  var v=source("钥匙仍在手中。",1);
  var d=new ChapterDigest("work","chapter",1,v.basis(),ChapterDigest.hash(v),ChapterDigest.PROTOCOL,"offline",
   List.of(new ChapterDigest.Item(ChapterDigest.Kind.EVENT,ChapterDigest.Frame.DREAM,"钥匙落海",List.of(new ChapterDigest.Evidence(0,4,"钥匙落海")))));
  assertFalse(d.matches(v));
  assertThrows(IllegalArgumentException.class,()->new ChapterDigest.Evidence(3,1,"钥匙"));
 }
}
