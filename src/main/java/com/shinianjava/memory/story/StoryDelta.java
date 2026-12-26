package com.shinianjava.memory.story;

import com.shinianjava.memory.chapter.ChapterDigest.Evidence;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import java.util.*;

/** Derived statements, never an independent source of truth or permission. */
public record StoryDelta(List<Character> characters,List<Fact> facts) {
 public enum Kind { ATTRIBUTE,STATE,RELATION,KNOWLEDGE,EVENT,FORESHADOW }
 public enum Frame { NARRATED,CHARACTER_BELIEF,DREAM,LIE,UNCERTAIN }
 public enum Change { SET,REMOVE }
 public enum Time { CURRENT,PAST,UNRESOLVED }
 public record Character(String id,String name,List<String> aliases,List<Evidence> evidence) {
  public Character {
   requireId(id);text(name,80);aliases=List.copyOf(aliases);evidence=checkEvidence(evidence);
   if(aliases.size()>8)throw invalid();aliases.forEach(a->text(a,80));
  }
 }
 public record Fact(Kind kind,String subject,String predicate,String target,String value,Frame frame,String holder,
                    Time time,String storyTime,List<Evidence> evidence,Change change) {
  public Fact(Kind kind,String subject,String predicate,String target,String value,Frame frame,String holder,Time time,String storyTime,List<Evidence> evidence){
   this(kind,subject,predicate,target,value,frame,holder,time,storyTime,evidence,Change.SET);
  }
  public Fact {
   change=change==null?Change.SET:change;
   if(kind==Kind.EVENT&&change!=Change.SET)throw invalid();
   requireId(subject);if(target!=null)requireId(target);if(holder!=null)requireId(holder);
   text(predicate,80);text(value,500);if(storyTime!=null)text(storyTime,100);evidence=checkEvidence(evidence);
   if(kind==null||frame==null||time==null)throw invalid();
   if((kind==Kind.KNOWLEDGE||frame==Frame.CHARACTER_BELIEF||frame==Frame.DREAM||frame==Frame.LIE)&&holder==null)throw invalid();
   if(frame==Frame.NARRATED&&kind!=Kind.KNOWLEDGE&&holder!=null)throw invalid();
   if(kind==Kind.FORESHADOW&&!Set.of("OPEN","RESOLVED","UNCERTAIN").contains(value))throw invalid();
  }
 }
 public StoryDelta {
  characters=List.copyOf(characters);facts=List.copyOf(facts);
  if(characters.size()>16||facts.size()>32)throw invalid();
  var ids=new HashSet<String>();for(var c:characters)if(!ids.add(c.id()))throw invalid();
  for(var f:facts)if(!ids.contains(f.subject())||(f.target()!=null&&!ids.contains(f.target()))||(f.holder()!=null&&!ids.contains(f.holder())))throw invalid();
 }
 public boolean matches(Version source){
  for(var c:characters)if(!matches(source,c.evidence()))return false;
  for(var f:facts)if(!matches(source,f.evidence()))return false;
  return true;
 }
 private static boolean matches(Version source,List<Evidence> evidence){
  if(source==null)return false;
  for(var e:evidence)if(e.end()>source.content().length()||!source.content().substring(e.start(),e.end()).equals(e.quote()))return false;
  return true;
 }
 private static List<Evidence> checkEvidence(List<Evidence> evidence){var result=List.copyOf(evidence);if(result.isEmpty()||result.size()>3)throw invalid();return result;}
 public static void requireId(String id){if(id==null||!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))throw invalid();}
 private static void text(String value,int max){if(value==null||value.isBlank()||value.length()>max)throw invalid();}
 private static IllegalArgumentException invalid(){return new IllegalArgumentException("故事变化字段、实体归属或来源无效");}
}
