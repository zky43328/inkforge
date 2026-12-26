package com.shinianjava.application.memory;

import com.shinianjava.memory.chapter.ChapterDigest.Evidence;
import com.shinianjava.memory.story.StoryDelta;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Targets belong to one frozen source and prior projection, never to model-written fields. */
final class KnowledgeRetractionCatalog {
 record Target(String id,KnowledgeTransitionContext.Entry knowledge){}
 private final List<Target> targets;
 private final Map<String,KnowledgeTransitionContext.Entry> byId;
 KnowledgeRetractionCatalog(KnowledgeTransitionContext prior){
  String scope=new JsonMapper().writeValueAsString(prior);
  var rows=new ArrayList<Target>();var lookup=new LinkedHashMap<String,KnowledgeTransitionContext.Entry>();
  for(var entry:prior.entries()){
   String id="K"+UUID.nameUUIDFromBytes((scope+"|"+rows.size()).getBytes(StandardCharsets.UTF_8));
   rows.add(new Target(id,entry));lookup.put(id,entry);
  }
  targets=List.copyOf(rows);byId=Map.copyOf(lookup);
 }
 List<Target> targets(){return targets;}
 StoryDelta.Fact retract(String id,List<Evidence> evidence){
  var old=byId.get(id);if(old==null)throw new IllegalArgumentException("认知撤销编号不在本次目录中");
  return new StoryDelta.Fact(StoryDelta.Kind.KNOWLEDGE,old.subject(),old.predicate(),old.target(),old.value(),old.frame(),old.holder(),old.time(),old.storyTime(),evidence,StoryDelta.Change.REMOVE);
 }
}
