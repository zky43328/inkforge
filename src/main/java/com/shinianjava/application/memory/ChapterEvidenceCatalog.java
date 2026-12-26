package com.shinianjava.application.memory;

import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Request-local evidence anchors over an unchanged adopted version; never model-authored text. */
final class ChapterEvidenceCatalog {
 record Segment(String id,int start,int end,String text){}
 private final List<Segment> segments;
 private final Map<String,Segment> byId;
 ChapterEvidenceCatalog(Version source){
  String text=source.content();
  if(text.getBytes(StandardCharsets.UTF_8).length>196608)throw new IllegalArgumentException("章节证据输入超限");
  String prefix="E"+ChapterDigest.hash(source).substring(0,16)+":";
  var rows=new ArrayList<Segment>();int start=0,cursor=0,points=0;
  while(cursor<text.length()){
   int cp=text.codePointAt(cursor);cursor+=Character.charCount(cp);points++;
   if(points>=256||"。！？.!?\n".indexOf(cp)>=0){add(rows,prefix,text,start,cursor);start=cursor;points=0;}
  }
  if(start<text.length())add(rows,prefix,text,start,text.length());
  segments=List.copyOf(rows);var lookup=new LinkedHashMap<String,Segment>();for(var row:rows)lookup.put(row.id(),row);byId=Map.copyOf(lookup);
 }
 private static void add(List<Segment> rows,String prefix,String text,int start,int end){
  String quote=text.substring(start,end);if(quote.isBlank())return;
  if(rows.size()>=2048)throw new IllegalArgumentException("章节证据片段过多");
  rows.add(new Segment(prefix+(rows.size()+1),start,end,quote));
 }
 List<Segment> segments(){return segments;}
 ChapterDigest.Evidence resolve(String id){
  var row=byId.get(id);if(row==null)throw new IllegalArgumentException("证据编号不在本次原文目录中");
  return new ChapterDigest.Evidence(row.start(),row.end(),row.text());
 }
}
