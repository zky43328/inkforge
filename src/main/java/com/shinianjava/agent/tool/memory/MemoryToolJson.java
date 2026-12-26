package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.harness.ToolExecutor;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.Set;

/** Strict, bounded tool arguments. No model-selected work or conversation scope. */
final class MemoryToolJson {
 static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
   .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 private MemoryToolJson(){}
 static JsonNode object(String args,Set<String> keys){
  if(args==null||args.length()>4096)throw new IllegalArgumentException();
  var n=JSON.readTree(args);
  if(n==null||!n.isObject()||n.size()!=keys.size())throw new IllegalArgumentException();
  for(String key:keys)if(!n.has(key))throw new IllegalArgumentException();
  return n;
 }
 static String text(JsonNode n,String key,int max,boolean empty){
  var v=n.get(key);
  if(v==null||!v.isTextual()||v.asText().length()>max||(!empty&&v.asText().isBlank()))throw new IllegalArgumentException();
  return v.asText();
 }
 static int integer(JsonNode n,String key,int min,int max){
  var v=n.get(key);
  if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.asInt()<min||v.asInt()>max)throw new IllegalArgumentException();
  return v.asInt();
 }
 static ToolExecutor.Result invalid(){return new ToolExecutor.Result("INVALID_TOOL_ARGUMENTS","{\"status\":\"INVALID_TOOL_ARGUMENTS\"}");}
}
