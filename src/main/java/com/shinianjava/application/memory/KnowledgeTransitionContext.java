package com.shinianjava.application.memory;

import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.story.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import java.util.*;

/** Bounded, derived prior knowledge; current prose must supply evidence for any retraction. */
public record KnowledgeTransitionContext(String workId,String chapterId,int version,String sourceHash,List<Entry> entries) {
 public record Entry(Ref source,String sourceHash,String subject,String predicate,String target,String value,
   StoryDelta.Frame frame,String holder,StoryDelta.Time time,String storyTime) {
  static Entry from(StoryProjection.SourcedFact s){var f=s.fact();return new Entry(s.source(),s.sourceHash(),f.subject(),f.predicate(),f.target(),f.value(),f.frame(),f.holder(),f.time(),f.storyTime());}
  boolean sameSlot(StoryDelta.Fact f){return subject.equals(f.subject())&&predicate.equals(f.predicate())&&Objects.equals(target,f.target())&&Objects.equals(holder,f.holder())&&time==f.time();}
  private boolean matches(StoryDelta.Fact f){return sameSlot(f)&&frame==f.frame()&&value.equals(f.value())&&Objects.equals(storyTime,f.storyTime());}
 }
 public KnowledgeTransitionContext {entries=List.copyOf(entries);if(entries.size()>64||new HashSet<>(entries).size()!=entries.size())throw new IllegalArgumentException("前章认知目录超限或重复");}
 public static KnowledgeTransitionContext empty(Version source){return new KnowledgeTransitionContext(source.workId(),source.chapterId(),source.version(),ChapterDigest.hash(source),List.of());}
 public static KnowledgeTransitionContext before(Version source,Library library,ChapterDigestView memory){
  var target=library.find(source.chapterId());
  if(target==null||!source.workId().equals(target.workId())||!source.equals(target.find(target.acceptedVersion())))throw new IllegalArgumentException("认知目录章节来源不匹配");
  var prefix=library.chapters().stream().filter(d->d.position()<target.position()).map(d->d.find(d.acceptedVersion())).toList();
  if(prefix.stream().anyMatch(Objects::isNull)||!source.basis().preceding().equals(prefix.stream().map(v->new Ref(v.chapterId(),v.version())).toList()))throw new IllegalArgumentException("认知目录前章依据不匹配");
  return fromProjection(source,StoryProjection.build(source.workId(),library.revision(),prefix,memory));
 }
 static KnowledgeTransitionContext fromProjection(Version source,StoryProjection projection){
  if(!source.workId().equals(projection.workId())||!source.basis().preceding().equals(projection.covered()))
   throw new IllegalArgumentException("前章认知没有覆盖目标采用版的完整前序");
  if(!"READY".equals(projection.availability()))throw new IllegalArgumentException("前章认知缺失或冲突，不能继续提取");
  var rows=projection.perspectives().stream().filter(s->s.fact().kind()==StoryDelta.Kind.KNOWLEDGE&&s.fact().time()==StoryDelta.Time.CURRENT).map(Entry::from).toList();
  return new KnowledgeTransitionContext(source.workId(),source.chapterId(),source.version(),ChapterDigest.hash(source),rows);
 }
 public void requireSource(Version source){if(!workId.equals(source.workId())||!chapterId.equals(source.chapterId())||version!=source.version()||!sourceHash.equals(ChapterDigest.hash(source)))throw new IllegalArgumentException("认知目录来源已变化");}
 public void validate(Version source,ChapterDigest digest){
  requireSource(source);if(digest==null||digest.story()==null||!digest.matches(source))throw new IllegalArgumentException("认知变化来源无效");
  validateRetractions(source,digest.story());
 }
 void validateRetractions(Version source,StoryDelta story){
  requireSource(source);
  for(var f:story.facts())if(f.kind()==StoryDelta.Kind.KNOWLEDGE&&f.change()==StoryDelta.Change.REMOVE){
   // Legacy projection removes a knowledge slot across frames; reject ambiguous slots instead of deleting extra beliefs.
   if(entries.stream().filter(e->e.sameSlot(f)).count()!=1||entries.stream().noneMatch(e->e.matches(f)))throw new IllegalArgumentException("认知撤销必须精确引用唯一的前章条目");
  }
 }
}
