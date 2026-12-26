package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.story.StoryIdentityCatalog.Identity;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.llm.ModelClient;
import org.springframework.stereotype.Component;
import java.util.List;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.json.JsonMapper;
@Component
public final class ChatMemoryCorrectionGenerator implements MemoryCorrectionGenerator {
 private final ModelClient model;private final JsonMapper json=new JsonMapper();
 public ChatMemoryCorrectionGenerator(ModelClient model){this.model=model;}
 public ChapterDigest generate(Version source,ChapterDigest previous,List<Identity> catalog,String authorNote) throws Exception {
  return generate(source,previous,catalog,authorNote,KnowledgeTransitionContext.empty(source));
 }
 @Override public ChapterDigest generate(Version source,ChapterDigest previous,List<Identity> catalog,String authorNote,KnowledgeTransitionContext prior) throws Exception {
  prior.requireSource(source);
  if(previous==null||!previous.matches(source)||previous.story()==null||authorNote==null||authorNote.isBlank()||authorNote.length()>2000||catalog.size()>128)throw new IllegalArgumentException("纠正输入无效");
  record Input(String title,String content,Object basis,Object identityCatalog,ChapterDigest previous,String authorNote,List<ChapterEvidenceCatalog.Segment> evidenceSegments,List<KnowledgeRetractionCatalog.Target> priorKnowledge){}
  String payload=json.writeValueAsString(new Input(source.title(),source.content(),source.basis(),catalog,previous,authorNote,new ChapterEvidenceCatalog(source).segments(),new KnowledgeRetractionCatalog(prior).targets()));
  if(payload.getBytes(StandardCharsets.UTF_8).length>196608)throw new IllegalArgumentException("纠正输入超限，请缩小范围");
  String name=model.modelName();
  var raw=model.completeJson(BuiltinPrompt.CHAPTER_DIGEST.text()+"\n\n"+BuiltinPrompt.MEMORY_CORRECTION.text(),List.of(new ChatMessage("user",payload)),4096).requireCompleteText();
  return ChatChapterDigestGenerator.parseRetractions(source,catalog,raw,name,prior);
 }
}
