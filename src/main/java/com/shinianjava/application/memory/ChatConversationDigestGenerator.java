package com.shinianjava.application.memory;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.conversation.ConversationDigest;
import com.shinianjava.llm.ModelClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Component
public final class ChatConversationDigestGenerator implements ConversationDigestGenerator {
 private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
   .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 private final ModelClient model;
 public ChatConversationDigestGenerator(ModelClient model){this.model=model;}
 public ConversationDigest generate(String work,String conversation,List<ChatMessage> originals,int from,int through) throws Exception {
  record Source(int messageIndex,String role,String content){}
  var source=new ArrayList<Source>();for(int i=from;i<through;i++)source.add(new Source(i,originals.get(i).role(),originals.get(i).content()));
  String encoded=JSON.writeValueAsString(source);
  if(encoded.getBytes(StandardCharsets.UTF_8).length>32768)throw new IllegalArgumentException("摘要输入超过预算");
  String name=model.modelName();
  String output=model.completeJson(BuiltinPrompt.CONVERSATION_DIGEST.text(),List.of(new ChatMessage("user",encoded)),2048).requireCompleteText();
  if(output.getBytes(StandardCharsets.UTF_8).length>12288)throw new IllegalArgumentException("摘要输出超过预算");
  var node=JSON.readTree(output);
  if(node==null||!node.isObject()||node.size()!=2||!"conversation-digest-v1".equals(node.path("schemaVersion").asString())
    ||!node.path("items").isArray()||node.path("items").size()>12)throw new IllegalArgumentException("摘要 JSON 协议错误");
  var items=new ArrayList<ConversationDigest.Item>();
  for(var item:node.path("items")) {
   if(!item.isObject()||item.size()!=3||!item.path("kind").isTextual()||!item.path("text").isTextual()
     ||!item.path("evidence").isArray())throw new IllegalArgumentException("摘要项目协议错误");
   var evidence=new ArrayList<ConversationDigest.Evidence>();
   for(var e:item.path("evidence")) {
    if(!e.isObject()||e.size()!=2||!e.path("messageIndex").isIntegralNumber()||!e.path("messageIndex").canConvertToInt()
       ||!e.path("quote").isTextual())throw new IllegalArgumentException("摘要来源协议错误");
    evidence.add(new ConversationDigest.Evidence(e.path("messageIndex").asInt(),e.path("quote").asString()));
   }
   items.add(new ConversationDigest.Item(ConversationDigest.Kind.valueOf(item.path("kind").asString()),item.path("text").asString(),evidence));
  }
  var result=new ConversationDigest(work,conversation,from,through,ConversationDigest.hash(originals,from,through),
    ConversationMemoryService.PROTOCOL,name,items);
  if(!result.matches(originals))throw new IllegalArgumentException("摘要逐字来源不匹配");
  return result;
 }
}
