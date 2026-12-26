package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.story.StoryDelta;
import java.util.*;
/** Complete bounded diff; never silently hides changes behind a shortened preview. */
public final class MemoryCorrectionReview {
 private MemoryCorrectionReview(){}
 public static String render(int position,int version,ChapterDigest before,ChapterDigest after){
  var removed=new ArrayList<String>();var added=new ArrayList<String>();
  diff(before.items(),after.items(),removed,added,MemoryCorrectionReview::item);
  if(before.story()==null||after.story()==null)throw new IllegalArgumentException("纠正需要结构化记忆");
  diff(before.story().characters(),after.story().characters(),removed,added,MemoryCorrectionReview::character);
  diff(before.story().facts(),after.story().facts(),removed,added,MemoryCorrectionReview::fact);
  if(removed.isEmpty()&&added.isEmpty())throw new IllegalArgumentException("没有可审阅的记忆变化");
  if(removed.size()+added.size()>8)throw new IllegalArgumentException("纠正范围过大，请一次纠正一个具体问题");
  String text="第 "+position+" 章（已采用第 "+version+" 版）的记忆纠正提案：\n\n纠正前：\n"+section(removed)+"\n\n纠正后：\n"+section(added)
   +"\n\n以上仅是提取记忆的候选变化，正文和采用版本保持原样。请核对原文出处，明确确认或拒绝；确认后，下游章节记忆将标为待重新提取。若要改变故事事实，请修改正文并审阅采用。";
  if(text.length()>12000)throw new IllegalArgumentException("纠正审阅内容过长，请缩小范围");
  return text;
 }
 private static <T> void diff(List<T> old,List<T> next,List<String> removed,List<String> added,java.util.function.Function<T,String> render){
  // Order is observable in timelines. A positional diff also exposes moves, rather than hiding them as a set match.
  for(int index=0;index<Math.max(old.size(),next.size());index++){
   T before=index<old.size()?old.get(index):null;T after=index<next.size()?next.get(index):null;
   if(Objects.equals(before,after))continue;
   String label="第"+(index+1)+"项：";
   if(before!=null)removed.add(label+render.apply(before));
   if(after!=null)added.add(label+render.apply(after));
  }
 }
 private static String section(List<String> entries){return entries.isEmpty()?"（无）":String.join("\n",entries.stream().map(s->"- "+s).toList());}
 private static String item(ChapterDigest.Item i){return "摘要 ["+frame(i.frame().name())+" / "+i.kind()+"] "+i.text()+evidence(i.evidence());}
 private static String character(StoryDelta.Character c){return "人物 "+c.name()+"；身份 "+c.id()+"；别名 "+c.aliases()+evidence(c.evidence());}
 private static String fact(StoryDelta.Fact f){return "事实 ["+frame(f.frame().name())+" / "+f.kind()+"] 主体="+f.subject()+"；关系/属性="+f.predicate()+"；对象="+f.target()+"；值="+f.value()+"；认知者="+f.holder()+"；时间="+f.time()+"；故事时间="+f.storyTime()+"；操作="+f.change()+evidence(f.evidence());}
 private static String frame(String value){return switch(value){case "NARRATED"->"叙述事实";case "DREAM"->"梦境";case "CHARACTER_BELIEF"->"人物认知";case "LIE"->"谎言";default->"不确定";};}
 private static String evidence(List<ChapterDigest.Evidence> evidence){return String.join("",evidence.stream().map(e->"\n  原文 ["+e.start()+","+e.end()+")：「"+e.quote()+"」").toList());}
}
