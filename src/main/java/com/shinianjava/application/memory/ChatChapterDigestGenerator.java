package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.ChapterDigest.*;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import com.shinianjava.memory.story.*;
import java.nio.charset.StandardCharsets;
@Component
public final class ChatChapterDigestGenerator implements ChapterDigestGenerator {
 private final ModelClient model;
 private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
   .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 public ChatChapterDigestGenerator(ModelClient model){this.model=model;}
 public ChapterDigest generate(Version source) throws Exception {return generate(source,List.of());}
 @Override public ChapterDigest generate(Version source,List<StoryIdentityCatalog.Identity> catalog) throws Exception {
  return generate(source,catalog,KnowledgeTransitionContext.empty(source));
 }
 @Override public ChapterDigest generate(Version source,List<StoryIdentityCatalog.Identity> catalog,KnowledgeTransitionContext prior) throws Exception {
  prior.requireSource(source);
  record Source(String title,String content,Object basis,List<StoryIdentityCatalog.Identity> identityCatalog,List<ChapterEvidenceCatalog.Segment> evidenceSegments,List<KnowledgeRetractionCatalog.Target> priorKnowledge){}
  if(catalog.size()>128||catalog.stream().map(StoryIdentityCatalog.Identity::id).distinct().count()!=catalog.size())throw new IllegalArgumentException("身份目录无效");
  String input=JSON.writeValueAsString(new Source(source.title(),source.content(),source.basis(),catalog,new ChapterEvidenceCatalog(source).segments(),new KnowledgeRetractionCatalog(prior).targets()));
  if(input.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>196608)throw new IllegalArgumentException("章节摘要输入超限");
  String name=model.modelName();
  String raw=model.completeJson(BuiltinPrompt.CHAPTER_DIGEST.text(),List.of(new ChatMessage("user",input)),4096).requireCompleteText();
  return parseRetractions(source,catalog,raw,name,prior);
 }
 static ChapterDigest parse(Version source,List<StoryIdentityCatalog.Identity> catalog,String raw,String name){
  return parse(source,catalog,raw,name,null);
 }
 static ChapterDigest parseEvidence(Version source,List<StoryIdentityCatalog.Identity> catalog,String raw,String name){
  return parse(source,catalog,raw,name,new ChapterEvidenceCatalog(source));
 }
 static ChapterDigest parseRetractions(Version source,List<StoryIdentityCatalog.Identity> catalog,String raw,String name,KnowledgeTransitionContext prior){
  prior.requireSource(source);
  var digest=parse(source,catalog,raw,name,new ChapterEvidenceCatalog(source),new KnowledgeRetractionCatalog(prior));
  prior.validate(source,digest);return digest;
 }
 private static ChapterDigest parse(Version source,List<StoryIdentityCatalog.Identity> catalog,String raw,String name,ChapterEvidenceCatalog anchors){
  return parse(source,catalog,raw,name,anchors,null);
 }
 private static ChapterDigest parse(Version source,List<StoryIdentityCatalog.Identity> catalog,String raw,String name,ChapterEvidenceCatalog anchors,KnowledgeRetractionCatalog retractions){
  if(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>ChapterDigest.MAX_BYTES)throw new IllegalArgumentException("章节摘要输出超限");
  var root=JSON.readTree(raw);
  String protocol=retractions!=null?"chapter-digest-evidence-v2":anchors==null?"chapter-digest-v2":"chapter-digest-evidence-v1";
  String evidenceKey=anchors==null?"quotes":"evidenceIds";
  if(root==null||!root.isObject()||root.size()!=3||!protocol.equals(root.path("schemaVersion").asString())
    ||!root.path("items").isArray()||root.path("items").size()>12)throw new IllegalArgumentException("章节摘要协议错误");
  var items=new ArrayList<Item>();
  for(var item:root.path("items")) {
   if(!item.isObject()||item.size()!=4||!item.path("kind").isTextual()||!item.path("frame").isTextual()
    ||!item.path("text").isTextual()||!item.path(evidenceKey).isArray())throw new IllegalArgumentException("章节摘要条目错误");
   var evidence=evidence(item.path(evidenceKey),source,anchors);
   items.add(new Item(Kind.valueOf(item.path("kind").asString()),Frame.valueOf(item.path("frame").asString()),item.path("text").asString(),evidence));
  }
  var story=parseStory(root.path("story"),source,catalog,anchors,retractions);
  var digest=new ChapterDigest(source.workId(),source.chapterId(),source.version(),source.basis(),ChapterDigest.hash(source),ChapterDigest.PROTOCOL,name,items,story);
  if(!digest.matches(source)||JSON.writeValueAsBytes(digest).length>ChapterDigest.MAX_BYTES)throw new IllegalArgumentException("章节摘要来源或预算无效");
  return digest;
 }
 static StoryDelta parseStory(JsonNode node,Version source,List<StoryIdentityCatalog.Identity> catalog,ChapterEvidenceCatalog anchors,KnowledgeRetractionCatalog retractions){
  String evidenceKey=anchors==null?"quotes":"evidenceIds";
  if(!node.isObject()||node.size()!=(retractions==null?2:3)||!node.path("characters").isArray()||!node.path("facts").isArray()
    ||node.path("characters").size()>16||node.path("facts").size()>32)throw new IllegalArgumentException("故事变化协议无效");
  if(retractions!=null&&(!node.path("retractions").isArray()||node.path("facts").size()+node.path("retractions").size()>32))throw new IllegalArgumentException("认知撤销协议或总条数无效");
  var known=new HashSet<String>();catalog.forEach(c->known.add(c.id()));
  var references=new HashMap<String,String>();var people=new ArrayList<StoryDelta.Character>();
  for(var person:node.path("characters")){
   if(!person.isObject()||person.size()!=4||!person.path("ref").isTextual()||!person.path("name").isTextual()
     ||!person.path("aliases").isArray())throw new IllegalArgumentException("人物字段错误");
   String ref=person.path("ref").asString();String id;
   if(ref.matches("new:[A-Za-z0-9_-]{1,32}"))id=UUID.nameUUIDFromBytes((source.workId()+"|"+source.chapterId()+"|"+source.version()+"|"+ref).getBytes(StandardCharsets.UTF_8)).toString();
   else if(known.contains(ref))id=ref;else throw new IllegalArgumentException("人物不在本作品身份目录中");
   if(references.putIfAbsent(ref,id)!=null)throw new IllegalArgumentException("重复人物引用");
   var aliases=new ArrayList<String>();for(var alias:person.path("aliases")){if(!alias.isTextual())throw new IllegalArgumentException("别名字段错误");aliases.add(alias.asString());}
   people.add(new StoryDelta.Character(id,person.path("name").asString(),aliases,evidence(person.path(evidenceKey),source,anchors)));
  }
  var facts=new ArrayList<StoryDelta.Fact>();
  for(var f:node.path("facts")){
   if(!f.isObject()||f.size()!=11)throw new IllegalArgumentException("故事事实字段错误");
   for(String key:List.of("kind","subject","predicate","value","frame","time","change"))if(!f.path(key).isTextual())throw new IllegalArgumentException("故事事实字段类型错误");
   for(String key:List.of("target","holder","storyTime"))if(!f.has(key)||(!f.get(key).isNull()&&!f.get(key).isTextual()))throw new IllegalArgumentException("可空字段错误");
   if(retractions!=null&&"KNOWLEDGE".equals(f.path("kind").asString())&&"REMOVE".equals(f.path("change").asString()))throw new IllegalArgumentException("认知撤销必须使用目标编号");
   facts.add(new StoryDelta.Fact(StoryDelta.Kind.valueOf(f.path("kind").asString()),resolve(f.path("subject"),references),f.path("predicate").asString(),
    resolve(f.path("target"),references),f.path("value").asString(),StoryDelta.Frame.valueOf(f.path("frame").asString()),resolve(f.path("holder"),references),
    StoryDelta.Time.valueOf(f.path("time").asString()),f.path("storyTime").isNull()?null:f.path("storyTime").asString(),evidence(f.path(evidenceKey),source,anchors),StoryDelta.Change.valueOf(f.path("change").asString())));
  }
  if(retractions!=null){
   var selected=new HashSet<String>();
   for(var r:node.path("retractions")){
    if(!r.isObject()||r.size()!=2||!r.path("targetId").isTextual()||!selected.add(r.path("targetId").asString()))throw new IllegalArgumentException("认知撤销字段错误或编号重复");
    facts.add(retractions.retract(r.path("targetId").asString(),evidence(r.path("evidenceIds"),source,anchors)));
   }
  }
  return new StoryDelta(people,facts);
 }
 private static String resolve(JsonNode field,Map<String,String> references){
  if(field.isNull())return null;String id=field.isTextual()?references.get(field.asString()):null;
  if(id==null)throw new IllegalArgumentException("事实引用未声明或跨作品人物");return id;
 }
 private static List<Evidence> evidence(JsonNode node,Version source,ChapterEvidenceCatalog anchors){
  if(!node.isArray()||node.size()<1||node.size()>3)throw new IllegalArgumentException("来源引用错误");
  var result=new ArrayList<Evidence>();var selected=new HashSet<String>();for(var q:node){
   if(!q.isTextual())throw new IllegalArgumentException("来源引用错误");String quote=q.asString();int start=source.content().indexOf(quote);
   if(anchors!=null){if(!selected.add(quote))throw new IllegalArgumentException("证据编号重复");result.add(anchors.resolve(quote));continue;}
   if(start<0)throw new IllegalArgumentException("来源引用不在原文");result.add(new Evidence(start,start+quote.length(),quote));
  }return result;
 }

}
