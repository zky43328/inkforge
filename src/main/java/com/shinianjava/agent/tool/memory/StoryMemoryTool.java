package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.*;
import com.shinianjava.application.memory.ChapterMemoryRecallService;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.memory.story.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.util.*;
import tools.jackson.databind.node.ObjectNode;
import static com.shinianjava.agent.tool.memory.MemoryToolJson.*;

/** Author view, deliberately not registered as a role-agent capability. */
@Component @Profile("mysql")
public final class StoryMemoryTool implements DialogueTool {
 private static final Set<String> SECTIONS=Set.of("CHAPTERS","SUMMARIES","CHARACTERS","CURRENT","PERSPECTIVES","TIMELINE","THREADS");
 private final ChapterMemoryRecallService service;
 public StoryMemoryTool(ChapterMemoryRecallService service){this.service=service;}
 public ToolExecutor bind(DialogueContext context){
  var frozen=service.freeze(context.work().id());
  return new ToolExecutor(){
   public void verifyBasis(){service.requireUnchanged(frozen);}
   public ToolDefinition definition(){return new ToolDefinition("read_story_memory",
    "查看当前作品的章节目录、章节摘要、人物、当前状态、角色认知/梦境、事件或伏笔。section选择CHAPTERS/SUMMARIES/CHARACTERS/CURRENT/PERSPECTIVES/TIMELINE/THREADS。query按原词/人物姓名或别名匹配，空串列出；entityId为空或人物UUID（目录/摘要仅支持空串），offset从0开始，limit为1至6。只读派生记忆，缺口不代表没发生，READY不证明提取语义正确。依据原文用read_chapter_source回查。",
    """
    {"type":"object","properties":{"section":{"type":"string","enum":["CHAPTERS","SUMMARIES","CHARACTERS","CURRENT","PERSPECTIVES","TIMELINE","THREADS"]},"query":{"type":"string","maxLength":80},"entityId":{"type":"string","maxLength":36},"offset":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":6}},"required":["section","query","entityId","offset","limit"],"additionalProperties":false}
    """);}
   public Result execute(String args){
    String section,q,entity;int offset,limit;
    try{
     var n=object(args,Set.of("section","query","entityId","offset","limit"));
     section=text(n,"section",20,false);q=text(n,"query",80,true);entity=text(n,"entityId",36,true);
     if(!SECTIONS.contains(section))return invalid();if(!entity.isEmpty())StoryDelta.requireId(entity);
     if(!entity.isEmpty()&&Set.of("CHAPTERS","SUMMARIES").contains(section))return invalid();
     offset=integer(n,"offset",0,Integer.MAX_VALUE);limit=integer(n,"limit",1,6);
    }catch(tools.jackson.core.JacksonException|IllegalArgumentException e){return invalid();}
    verifyBasis();var projection=frozen.story();var rows=new ArrayList<ObjectNode>();
    var names=new HashSet<String>();
    for(var p:projection.characters())if(q.isEmpty()||p.name().contains(q)||p.aliases().stream().anyMatch(a->a.contains(q)))names.add(p.id());
    if(section.equals("CHAPTERS")){
     for(var doc:frozen.library().chapters())if(entity.isEmpty()){
      var target=doc.target();if(!q.isEmpty()&&(target==null||!target.title().contains(q)))continue;
      rows.add(JSON.createObjectNode().put("chapterId",doc.id()).put("position",doc.position())
       .set("acceptedVersion",JSON.valueToTree(doc.acceptedVersion())));
      rows.get(rows.size()-1).set("pendingVersion",JSON.valueToTree(doc.pendingVersion()));
      rows.get(rows.size()-1).put("title",target==null?"":target.title());
      var entry=frozen.memory().chapters().stream().filter(e->e.source().chapterId().equals(doc.id())).findFirst().orElse(null);
      rows.get(rows.size()-1).put("memoryState",entry==null?"NOT_ADOPTED":entry.state());
     }
    }else if(section.equals("SUMMARIES")){
     for(var entry:frozen.memory().chapters()){
      var digest=frozen.memory().find(entry.source().chapterId(),entry.source().version());if(digest==null)continue;
      for(var item:digest.items())if(q.isEmpty()||item.text().contains(q)){
       var row=JSON.createObjectNode().put("kind",item.kind().name()).put("frame",item.frame().name()).put("text",item.text())
        .put("sourceHash",digest.sourceHash()).put("protocol",digest.protocol());
       row.set("source",JSON.valueToTree(entry.source()));
       var evidence=row.putArray("evidence");for(var e:item.evidence())evidence.addObject().put("start",e.start()).put("end",e.end());
       rows.add(row);
      }
     }
    }else if(section.equals("CHARACTERS")){
     for(var p:projection.characters())if((entity.isEmpty()||entity.equals(p.id()))&&names.contains(p.id()))
      rows.add(JSON.valueToTree(p));
    }else{
     var facts=switch(section){case "CURRENT"->projection.current();case "PERSPECTIVES"->projection.perspectives();case "TIMELINE"->projection.timeline();default->projection.threads();};
     for(var item:facts){var f=item.fact();
      if(!entity.isEmpty()&&!entity.equals(f.subject())&&!entity.equals(f.target())&&!entity.equals(f.holder()))continue;
      if(!q.isEmpty()&&!names.contains(f.subject())&&!names.contains(f.target())&&!names.contains(f.holder())
        &&!f.predicate().contains(q)&&!f.value().contains(q)&&(f.storyTime()==null||!f.storyTime().contains(q)))continue;
      var row=JSON.createObjectNode();row.set("source",JSON.valueToTree(item.source()));row.put("sourceHash",item.sourceHash());
      row.put("kind",f.kind().name()).put("subject",f.subject()).put("predicate",f.predicate()).put("target",f.target())
       .put("value",f.value()).put("frame",f.frame().name()).put("holder",f.holder()).put("time",f.time().name()).put("storyTime",f.storyTime());
      var evidence=row.putArray("evidence");for(var e:f.evidence())evidence.addObject().put("start",e.start()).put("end",e.end());
      rows.add(row);
     }
    }
    String status=offset>=rows.size()?"NOT_FOUND":"OK";
    var out=JSON.createObjectNode().put("status",status).put("workId",frozen.workId()).put("chapterRevision",frozen.library().revision())
     .put("availability",projection.availability()).put("section",section).put("matchMode","LITERAL").put("executionAuthority",false)
     .put("derived",true).put("semanticAccuracyVerified",false).put("coveredCount",projection.covered().size()).put("missingCount",projection.missing().size())
     .put("conflictCount",projection.conflicts().size()).put("totalMatches",rows.size());
    out.set("missing",JSON.valueToTree(projection.missing().stream().limit(16).toList()));out.put("missingTruncated",projection.missing().size()>16);
    var items=out.putArray("items");int next=Math.min(offset,rows.size());
    while(next<rows.size()&&items.size()<limit){items.add(rows.get(next++));}
    out.put("nextOffset",next).put("hasMore",next<rows.size());
    return new Result(status,JSON.writeValueAsString(out));
   }
  };
 }
}
