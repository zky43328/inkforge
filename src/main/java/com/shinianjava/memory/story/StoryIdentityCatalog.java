package com.shinianjava.memory.story;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.writing.chapter.ChapterModels.*;
import java.util.*;
/** Identity hints only. Historical names are not current story facts. */
public final class StoryIdentityCatalog {
 private StoryIdentityCatalog(){}
 public record Identity(String id,String name,List<String> aliases) {
  public Identity {StoryDelta.requireId(id);aliases=List.copyOf(aliases);}
 }
 public static List<Identity> forSource(String work,Version source,Library library,List<ChapterMemoryTask> tasks){
  var target=library.find(source.chapterId());if(target==null||!work.equals(source.workId()))throw new IllegalArgumentException("身份目录来源无效");
  var ids=new LinkedHashMap<String,Identity>();
  for(var t:tasks){
   if(!work.equals(t.workId())||t.position()>target.position()||t.digest()==null||t.digest().story()==null)continue;
   var doc=library.find(t.chapterId());var original=doc==null?null:doc.find(t.version());
   if(original==null||!t.digest().matches(original))continue;
   for(var c:t.digest().story().characters()){
    var names=new LinkedHashSet<String>();var old=ids.get(c.id());if(old!=null){names.addAll(old.aliases());names.add(old.name());}
    names.addAll(c.aliases());names.remove(c.name());ids.put(c.id(),new Identity(c.id(),c.name(),List.copyOf(names)));
   }
  }
  if(ids.size()>128)throw new IllegalArgumentException("人物身份目录超过首版预算，未调用模型");
  return List.copyOf(ids.values());
 }
}
