package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.*;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import org.springframework.stereotype.Component;
import java.util.Set;
import static com.shinianjava.agent.tool.memory.MemoryToolJson.*;

/** Literal search of frozen original messages; neither summaries nor other conversations are searched. */
@Component
public final class ConversationSearchTool implements DialogueTool {
 public ToolExecutor bind(DialogueContext context){return new ToolExecutor(){
  public ToolDefinition definition(){return new ToolDefinition("search_conversation_history",
   "按原词检索本会话较早原话，query为1至80字符，beforeIndex为排他索引，limit为1至6。结果从近到远，nextBeforeIndex可向前翻页。助手建议不代表作者已确认；无跨作品、跨会话或素材访问。",
   """
   {"type":"object","properties":{"query":{"type":"string","minLength":1,"maxLength":80},"beforeIndex":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":6}},"required":["query","beforeIndex","limit"],"additionalProperties":false}
   """);}
  public Result execute(String args){
   try{
    var n=object(args,Set.of("query","beforeIndex","limit"));String q=text(n,"query",80,false);
    int before=integer(n,"beforeIndex",0,context.messages().size()-1),limit=integer(n,"limit",1,6);
    var out=JSON.createObjectNode().put("workId",context.work().id()).put("conversationId",context.conversationId())
     .put("throughMessageIndex",context.messages().size()-1).put("matchMode","LITERAL").put("executionAuthority",false);
    var items=out.putArray("messages");int next=0;
    for(int i=before-1;i>=0;i--){
     var m=context.messages().get(i);String raw=m.content();int hit=raw.indexOf(q);if(hit<0)continue;
     int start=Math.max(0,hit-200),end=Math.min(raw.length(),start+999);
     if(start>0&&Character.isLowSurrogate(raw.charAt(start))&&Character.isHighSurrogate(raw.charAt(start-1)))start--;
     if(end<raw.length()&&end>0&&Character.isHighSurrogate(raw.charAt(end-1)))end--;
     items.addObject().put("messageIndex",i).put("role",m.role()).put("start",start).put("end",end)
      .put("content",raw.substring(start,end)).put("truncated",start>0||end<raw.length());
     if(items.size()==limit){next=i;break;}
    }
    String status=items.isEmpty()?"NOT_FOUND":"OK";
    out.put("status",status).put("nextBeforeIndex",next).put("hasEarlier",next>0);
    return new Result(status,JSON.writeValueAsString(out));
   }catch(tools.jackson.core.JacksonException|IllegalArgumentException bad){return invalid();}
  }
 };}
}
