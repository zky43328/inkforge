package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.story.StoryIdentityCatalog.Identity;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import java.util.List;
@FunctionalInterface
public interface MemoryCorrectionGenerator {
 ChapterDigest generate(Version source,ChapterDigest previous,List<Identity> catalog,String authorNote) throws Exception;
 default ChapterDigest generate(Version source,ChapterDigest previous,List<Identity> catalog,String authorNote,KnowledgeTransitionContext prior) throws Exception {return generate(source,previous,catalog,authorNote);}
}
