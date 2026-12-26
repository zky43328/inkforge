package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.*;
import com.shinianjava.application.memory.MemoryCorrectionService;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static com.shinianjava.agent.tool.memory.MemoryToolJson.*;

/** Author-only audit metadata. Does not propose, apply, extract, adopt or expose chapter text. */
@Component @Profile("mysql")
public final class MemoryCorrectionHistoryTool implements DialogueTool {
 private final MemoryCorrectionService service;
 public MemoryCorrectionHistoryTool(MemoryCorrectionService service){this.service=service;}
 private record Page(int offset,int limit){}
 public ToolExecutor bind(DialogueContext context){
  String work=context.work().id();
  return new ToolExecutor(){
   private final Map<Page,List<MemoryCorrectionService.Audit>> observed=new LinkedHashMap<>();
   public ToolDefinition definition(){return new ToolDefinition("read_memory_corrections",
    "只读查看当前作品的记忆纠正历史及当前是否生效。offset从0开始，limit为1至5。state=APPLIED仅表示曾应用，effective才表示当前仍生效。返回审计编号、章节版本和状态，不返回完整前后文；不能据会话推测生效状态。不能确认、拒绝、重提取或修改记忆/正文。",
    """
    {"type":"object","properties":{"offset":{"type":"integer","minimum":0,"maximum":10000},"limit":{"type":"integer","minimum":1,"maximum":5}},"required":["offset","limit"],"additionalProperties":false}
    """);}
   public void verifyBasis(){
    for(var p:observed.entrySet())if(!p.getValue().equals(service.history(work,p.getKey().offset(),p.getKey().limit()+1)))
     throw new ResponseStatusException(HttpStatus.CONFLICT,"记忆纠正历史已变化，请重新回查");
   }
   public Result execute(String args){
    Page page;
    try{var n=object(args,Set.of("offset","limit"));page=new Page(integer(n,"offset",0,10000),integer(n,"limit",1,5));}
    catch(tools.jackson.core.JacksonException|IllegalArgumentException e){return invalid();}
    verifyBasis();
    var rows=observed.computeIfAbsent(page,p->List.copyOf(service.history(work,p.offset(),p.limit()+1)));
    if(rows.stream().anyMatch(a->!work.equals(a.correction().workId())))throw new IllegalStateException("纠正历史不得跨作品");
    String status=rows.isEmpty()?"NOT_FOUND":"OK";
    var out=JSON.createObjectNode().put("status",status).put("workId",work).put("executionAuthority",false)
     .put("fullDiffIncluded",false).put("observedSnapshot",true);
    var items=out.putArray("items");
    for(var audit:rows.stream().limit(page.limit()).toList()){
     var c=audit.correction();var row=items.addObject().put("id",c.id()).put("chapterId",c.chapterId()).put("position",c.position())
      .put("target",c.chapterNote()?"CHAPTER_NOTE":"STRUCTURED_MEMORY").put("version",c.version()).put("sourceHash",c.sourceHash()).put("state",c.state()).put("effective",audit.effective())
      .put("conversationId",c.conversationId()).put("sourceMessageIndex",c.sourceMessageIndex()).put("reviewMessageIndex",c.reviewMessageIndex());
     row.set("decisionMessageIndex",JSON.valueToTree(c.decisionMessageIndex()));
    }
    int next=page.offset()+items.size();boolean limited=next>10000;
    out.put("nextOffset",Math.min(next,10000)).put("hasMore",!limited&&rows.size()>page.limit()).put("paginationLimitReached",limited);
    verifyBasis();String body=JSON.writeValueAsString(out);
    if(body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>24576)throw new IllegalStateException("纠正历史工具输出超限");
    return new Result(status,body);
   }
  };
 }
}
