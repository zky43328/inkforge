package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.*;
import com.shinianjava.application.memory.ChapterMemoryRecallService;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.Ref;
import com.shinianjava.writing.chapter.ChapterSourceRange;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.util.HashMap;
import java.util.Set;
import java.util.TreeMap;
import static com.shinianjava.agent.tool.memory.MemoryToolJson.*;

@Component @Profile("mysql")
public final class ChapterSourceTool implements DialogueTool {
 private final ChapterMemoryRecallService service;
 public ChapterSourceTool(ChapterMemoryRecallService service){this.service=service;}
 public ToolExecutor bind(DialogueContext context){var frozen=service.freeze(context.work().id());return new ToolExecutor(){
  private final HashMap<Ref, TreeMap<Integer, Integer>> readRanges = new HashMap<>();

  public void verifyBasis(){service.requireUnchanged(frozen);}
  public ToolDefinition definition(){return new ToolDefinition("read_chapter_source",
   "回看当前作品指定章节版本原文。chapterId和version必须明确，可先查read_story_memory的CHAPTERS。start为UTF-16起点，length为1至2000；返回nextStart向后分页。明确区分当前采用、依据失效、待审和历史，不以旧稿覆盖当前事实，不读取其他作品或素材。",
   """
   {"type":"object","properties":{"chapterId":{"type":"string","minLength":1,"maxLength":64},"version":{"type":"integer","minimum":1},"start":{"type":"integer","minimum":0},"length":{"type":"integer","minimum":1,"maximum":2000}},"required":["chapterId","version","start","length"],"additionalProperties":false}
   """);}
  public Result execute(String args){
   String chapter;int version,start,length;
   try{
    var n=object(args,Set.of("chapterId","version","start","length"));chapter=text(n,"chapterId",64,false);
    version=integer(n,"version",1,Integer.MAX_VALUE);start=integer(n,"start",0,Integer.MAX_VALUE);length=integer(n,"length",1,ChapterSourceRange.MAX_LENGTH);
   }catch(tools.jackson.core.JacksonException|IllegalArgumentException e){return invalid();}
   verifyBasis();var doc=frozen.library().find(chapter);var source=doc==null?null:doc.find(version);
   if(source==null)return new Result("NOT_FOUND","{\"status\":\"NOT_FOUND\"}");
   int end;
   try { end = ChapterSourceRange.endOf(source, start, length); }
   catch(IllegalArgumentException e){return invalid();}
   var ranges = readRanges.computeIfAbsent(new Ref(chapter, version), ignored -> new TreeMap<>());
   var previous = ranges.floorEntry(start);
   if (previous != null && previous.getValue() >= end) {
    var alreadyRead = JSON.createObjectNode().put("status", Result.ALREADY_READ)
      .put("chapterId", chapter).put("version", version).put("start", start).put("end", end)
      .put("nextStart", end).put("hasMore", end < source.content().length())
      .put("message", "该范围已读，原文已在本轮此前的工具结果中。请使用已有原文。");
    return new Result(Result.ALREADY_READ, JSON.writeValueAsString(alreadyRead));
   }
   boolean adopted=ChapterSourceRange.adopted(doc,source);
   var entry=frozen.memory().chapters().stream().filter(e->e.source().chapterId().equals(chapter)&&e.source().version()==version).findFirst().orElse(null);
   boolean current=adopted&&entry!=null&&!Set.of("STALE","INVALID").contains(entry.state());
   String state=adopted?(current?"CURRENT_ADOPTED":"STALE_ADOPTED"):
     doc.pendingVersion()!=null&&doc.pendingVersion()==version?"PENDING_REVIEW":"HISTORICAL";
   var out=JSON.createObjectNode().put("status","OK").put("workId",frozen.workId()).put("chapterRevision",frozen.library().revision())
    .put("chapterId",chapter).put("version",version).put("position",doc.position()).put("title",source.title())
    .put("sourceHash",ChapterDigest.hash(source)).put("sourceState",state).put("currentStorySource",current).put("executionAuthority",false)
    .put("start",start).put("end",end).put("content",source.content().substring(start, end))
    .put("nextStart",end).put("hasMore",end<source.content().length());
   var result = new Result("OK",JSON.writeValueAsString(out));
   remember(ranges, start, end);
   return result;
  }
 };}

 // Merge overlapping or adjacent ranges. Gaps must remain readable on later calls.
 private static void remember(TreeMap<Integer, Integer> ranges, int start, int end) {
  if (start == end) return;
  var previous = ranges.floorEntry(start);
  if (previous != null && previous.getValue() >= start) {
   start = previous.getKey();
   end = Math.max(end, previous.getValue());
   ranges.remove(start);
  }
  for (var next = ranges.ceilingEntry(start); next != null && next.getKey() <= end;
       next = ranges.ceilingEntry(start)) {
   end = Math.max(end, next.getValue());
   ranges.remove(next.getKey());
  }
  ranges.put(start, end);
 }
}
