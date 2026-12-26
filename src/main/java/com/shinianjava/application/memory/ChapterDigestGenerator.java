package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.story.StoryIdentityCatalog.Identity;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import java.util.List;
@FunctionalInterface
public interface ChapterDigestGenerator {
 ChapterDigest generate(Version source) throws Exception;
 default ChapterDigest generate(Version source,List<Identity> catalog) throws Exception {return generate(source);}
 default ChapterDigest generate(Version source,List<Identity> catalog,KnowledgeTransitionContext prior) throws Exception {return generate(source,catalog);}
}
