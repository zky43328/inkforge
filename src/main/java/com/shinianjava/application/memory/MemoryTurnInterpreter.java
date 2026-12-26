package com.shinianjava.application.memory;
import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.chapter.ChapterModels.Directory;
import java.util.List;
@FunctionalInterface
public interface MemoryTurnInterpreter {
 enum Action { PROPOSE,PROPOSE_NOTE,CONFIRM,REJECT,REBUILD,REEXTRACT,HISTORY,DISCUSS }
 record Pending(String id,int chapterPosition,int version,int reviewMessageIndex,String reviewText,boolean chapterNote){
  public Pending(String id,int chapterPosition,int version,int reviewMessageIndex,String reviewText){this(id,chapterPosition,version,reviewMessageIndex,reviewText,false);}
 }
 record Input(List<ChatMessage> messages,ConversationMemory.Window memory,Directory chapters,Pending pending){public Input{messages=List.copyOf(messages);}}
 record Decision(Action action,Integer chapterPosition,String correctionId,String quote){}
 Decision interpret(Input input);
}
