package com.shinianjava.memory.story;

import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import java.util.*;
import java.util.function.Function;

/** Rebuilt from the contiguous, valid adopted prefix. Narrative order is not story time. */
public record StoryProjection(String workId,long chapterRevision,String availability,List<Ref> covered,List<Ref> missing,
 List<Person> characters,List<SourcedFact> current,List<SourcedFact> perspectives,List<SourcedFact> timeline,
 List<SourcedFact> threads,List<String> conflicts) {
 public record Person(String id,String name,List<String> aliases){public Person{aliases=List.copyOf(aliases);}}
 public record SourcedFact(Ref source,String sourceHash,StoryDelta.Fact fact){}
 public record KnownFact(Ref source,String sourceHash,String subject,String predicate,String target,String value,StoryDelta.Frame frame,String storyTime){}
 public record CharacterView(String workId,long chapterRevision,String availability,String characterId,List<KnownFact> knowledge,List<Ref> missing){
  public CharacterView{knowledge=List.copyOf(knowledge);missing=List.copyOf(missing);}
 }
 public StoryProjection {
  covered=List.copyOf(covered);missing=List.copyOf(missing);characters=List.copyOf(characters);current=List.copyOf(current);
  perspectives=List.copyOf(perspectives);timeline=List.copyOf(timeline);threads=List.copyOf(threads);conflicts=List.copyOf(conflicts);
 }
 public CharacterView forCharacter(String id){
  StoryDelta.requireId(id);
  var person=characters.stream().filter(c->c.id().equals(id)).findFirst().orElse(null);
  var known=perspectives.stream().filter(f->f.fact().kind()==StoryDelta.Kind.KNOWLEDGE&&id.equals(f.fact().holder())&&f.fact().time()==StoryDelta.Time.CURRENT)
   .map(f->new KnownFact(f.source(),f.sourceHash(),f.fact().subject(),f.fact().predicate(),f.fact().target(),f.fact().value(),f.fact().frame(),f.fact().storyTime())).toList();
  return new CharacterView(workId,chapterRevision,availability,person==null?null:person.id(),known,missing);
 }
 public static StoryProjection build(String work,long revision,List<Version> adopted,ChapterDigestView view){
  return project(work,revision,adopted,source->{
   if(view==null||!work.equals(view.workId())||revision!=view.chapterRevision())return null;
   var digest=view.find(source.chapterId(),source.version());
   return digest==null||!digest.matches(source)?null:digest.story();
  });
 }
 public static StoryProjection fromDeltas(String work,long revision,List<Version> adopted,Map<Ref,StoryDelta> deltas){
  return project(work,revision,adopted,source->{
   var delta=deltas.get(new Ref(source.chapterId(),source.version()));
   return delta!=null&&delta.matches(source)?delta:null;
  });
 }
 private static StoryProjection project(String work,long revision,List<Version> adopted,Function<Version,StoryDelta> lookup){
  var people=new LinkedHashMap<String,Person>();var world=new LinkedHashMap<Slot,SourcedFact>();var perspective=new LinkedHashMap<Slot,SourcedFact>();
  var events=new ArrayList<SourcedFact>();var threads=new LinkedHashMap<Slot,SourcedFact>();var covered=new ArrayList<Ref>();var missing=new ArrayList<Ref>();var conflicts=new ArrayList<String>();
  boolean gap=false;
  for(var source:adopted){
   var ref=new Ref(source.chapterId(),source.version());
   var delta=gap||!work.equals(source.workId())?null:lookup.apply(source);
   if(delta==null){gap=true;missing.add(ref);continue;}
   covered.add(ref);
   String sourceHash=ChapterDigest.hash(source);
   for(var c:delta.characters()){
    var aliases=new LinkedHashSet<String>();var old=people.get(c.id());if(old!=null){aliases.addAll(old.aliases());aliases.add(old.name());}
    aliases.addAll(c.aliases());aliases.remove(c.name());people.put(c.id(),new Person(c.id(),c.name(),List.copyOf(aliases)));
   }
   var seen=new HashMap<Slot,String>();var blocked=new HashSet<Slot>();
   // Explicit knowledge retractions affect the preceding state, never the replacement in this chapter.
   // Apply them before SET so model array order does not turn a transition into a conflict or erase the new belief.
   for(var f:delta.facts())if(f.kind()==StoryDelta.Kind.KNOWLEDGE&&f.change()==StoryDelta.Change.REMOVE){
    var removed=key(f);perspective.keySet().removeIf(existing->sameRemovedState(existing,removed));
   }
   for(var f:delta.facts()){
    if(f.kind()==StoryDelta.Kind.KNOWLEDGE&&f.change()==StoryDelta.Change.REMOVE)continue;
    Slot key=key(f);var fact=new SourcedFact(ref,sourceHash,f);
    if(f.kind()==StoryDelta.Kind.EVENT){events.add(fact);continue;}
    if(blocked.contains(key))continue;
    String signature=f.change()+":"+f.value();
    String earlier=seen.putIfAbsent(key,signature);
    if(earlier!=null&&!earlier.equals(signature)){
     blocked.add(key);world.remove(key);perspective.remove(key);threads.remove(key);conflicts.add(ref.chapterId()+":"+ref.version()+":"+key);continue;
    }
    if(f.change()==StoryDelta.Change.REMOVE){
     world.remove(key);threads.remove(key);
     perspective.keySet().removeIf(existing->sameRemovedState(existing,key));continue;
    }
    if(f.frame()==StoryDelta.Frame.NARRATED&&f.time()==StoryDelta.Time.CURRENT&&f.kind()!=StoryDelta.Kind.KNOWLEDGE){
     if(f.kind()==StoryDelta.Kind.FORESHADOW)threads.put(key,fact);else world.put(key,fact);
    }else perspective.put(key,fact);
   }
  }
  String status=!conflicts.isEmpty()?"CONFLICT":missing.isEmpty()?"READY":"PARTIAL";
  return new StoryProjection(work,revision,status,covered,missing,new ArrayList<>(people.values()),new ArrayList<>(world.values()),new ArrayList<>(perspective.values()),events,new ArrayList<>(threads.values()),conflicts);
 }
 private record Slot(StoryDelta.Kind kind,String subject,String predicate,String target,StoryDelta.Frame frame,String holder,StoryDelta.Time time){}
 private static boolean sameRemovedState(Slot a,Slot b){
  if(b.kind()!=StoryDelta.Kind.KNOWLEDGE)return a.equals(b);
  return a.kind()==b.kind()&&a.subject().equals(b.subject())&&a.predicate().equals(b.predicate())&&Objects.equals(a.target(),b.target())
   &&Objects.equals(a.holder(),b.holder())&&a.time()==b.time();
 }
 private static Slot key(StoryDelta.Fact f){return new Slot(f.kind(),f.subject(),f.predicate(),
  (f.kind()==StoryDelta.Kind.RELATION||f.kind()==StoryDelta.Kind.KNOWLEDGE)?f.target():null,f.frame(),f.holder(),f.time());}
}
