package com.shinianjava.application.memory;

import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.memory.chapter.ChapterDigestView;
import com.shinianjava.memory.story.StoryProjection;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.Objects;

/** Source-bound author inspection. No enqueue, extraction, adoption, or memory mutation. */
@Service @Profile("mysql")
public final class ChapterMemoryRecallService {
 public record Frozen(String workId,Library library,ChapterDigestView memory,StoryProjection story){
  public Frozen {
   if(!workId.equals(memory.workId())||!workId.equals(story.workId())||library.revision()!=memory.chapterRevision()
      ||library.revision()!=story.chapterRevision()||library.chapters().stream().anyMatch(c->!workId.equals(c.workId())
      ||c.versions().stream().anyMatch(v->!workId.equals(v.workId())||!c.id().equals(v.chapterId()))))
    throw new IllegalArgumentException("记忆回查必须绑定同一作品及修订号");
  }
 }
 private final ChapterStore chapters;private final ChapterMemoryService memory;private final WorkCommitBoundary commits;
 public ChapterMemoryRecallService(ChapterStore chapters,ChapterMemoryService memory,WorkCommitBoundary commits){
  this.chapters=chapters;this.memory=memory;this.commits=commits;
 }
 public Frozen freeze(String work){return commits.inWork(work,()->{
  var library=chapters.read(work);var view=memory.inspect(work,library);
  var adopted=library.chapters().stream().map(d->d.find(d.acceptedVersion())).filter(Objects::nonNull).toList();
  return new Frozen(work,library,view,StoryProjection.build(work,library.revision(),adopted,view));
 });}
 public void requireUnchanged(Frozen frozen){commits.inWork(frozen.workId(),()->{
  chapters.requireRevision(frozen.workId(),frozen.library().revision());
  if(!memory.inspect(frozen.workId(),frozen.library()).equals(frozen.memory()))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"作品依据或记忆提取状态已变化，请按最新来源重新回查");
  return null;
 });}
}
