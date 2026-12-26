package com.shinianjava.application.memory;
import com.shinianjava.llm.*;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.conversation.model.ChatMessage;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.nio.charset.StandardCharsets;
@Component
public final class ChatMemoryTurnInterpreter implements MemoryTurnInterpreter {
 private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 private final ModelClient model;
 public ChatMemoryTurnInterpreter(ModelClient model){this.model=model;}
 public Decision interpret(Input input){try{
  record Reference(Object memory,Object chapters,Object pending){}
  String payload=JSON.writeValueAsString(new Reference(input.memory(),input.chapters(),input.pending()));
  var last=input.messages().get(input.messages().size()-1);
  if(!"user".equals(last.role())||payload.getBytes(StandardCharsets.UTF_8).length+last.content().getBytes(StandardCharsets.UTF_8).length>131072)throw new IllegalArgumentException();
  var n=JSON.readTree(model.completeJson(BuiltinPrompt.MEMORY_ACTION.text(),List.of(new ChatMessage("user",payload),last),1024).requireCompleteText());
  if(n==null||!n.isObject()||n.size()!=4||!n.path("action").isTextual()||!n.path("quote").isTextual()
    ||!n.has("chapterPosition")||!n.has("correctionId"))throw new IllegalArgumentException();
  var action=Action.valueOf(n.path("action").asString());String quote=n.path("quote").asString();
  if(quote.isBlank()||quote.length()>2000||!last.content().contains(quote))throw new IllegalArgumentException();
  Integer position=null;String id=null;
  if(action==Action.PROPOSE||action==Action.PROPOSE_NOTE||action==Action.REEXTRACT){
   if(!n.path("chapterPosition").isIntegralNumber()||!n.path("chapterPosition").canConvertToInt()||n.path("chapterPosition").asInt()<1||!n.get("correctionId").isNull())throw new IllegalArgumentException();
   position=n.path("chapterPosition").asInt();
  }else if(action==Action.CONFIRM||action==Action.REJECT){
   if(!n.get("chapterPosition").isNull()||!n.get("correctionId").isTextual()||input.pending()==null
     ||!input.pending().id().equals(n.get("correctionId").asString()))throw new IllegalArgumentException();
   id=input.pending().id();
  }else if(!n.get("chapterPosition").isNull()||!n.get("correctionId").isNull())throw new IllegalArgumentException();
  return new Decision(action,position,id,quote);
 }catch(ModelCallException e){throw e.atStage(ModelCallException.Stage.MEMORY_DECISION);}
 catch(InterruptedException e){Thread.currentThread().interrupt();throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INTERRUPTED,"记忆操作判断中断").atStage(ModelCallException.Stage.MEMORY_DECISION);}
 catch(java.io.IOException e){throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,"记忆操作判断请求失败").atStage(ModelCallException.Stage.MEMORY_DECISION);}
 catch(IllegalArgumentException|tools.jackson.core.JacksonException e){throw ModelCallException.diagnosed(ModelCallException.FailureCode.INVALID_DECISION_FIELDS,"记忆操作判断未通过校验，未执行写入").atStage(ModelCallException.Stage.MEMORY_DECISION);}}
}
