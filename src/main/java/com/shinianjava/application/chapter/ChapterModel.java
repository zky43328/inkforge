package com.shinianjava.application.chapter;

import com.shinianjava.agent.context.WritingContext;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.chapter.ChapterModels.*;
import java.util.List;
import java.util.Map;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.writing.chapter.PlotPlan;

/** A semantic proposal only; ChapterService authorizes every state change. */
public interface ChapterModel {
    enum Action { GENERATE, REVISE, ADOPT, RESTORE, DISCUSS, CLARIFY }
    record Input(List<ChatMessage> messages,WritingContext context,Library library,Display displayed,com.shinianjava.agent.context.ConversationMemory.Window memory,com.shinianjava.memory.chapter.ChapterDigestView chapterHistory,
                 Map<Ref, ChapterNote.Adopted> chapterNotes) {
        public Input(List<ChatMessage> messages, WritingContext context, Library library, Display displayed,
                     com.shinianjava.agent.context.ConversationMemory.Window memory,
                     com.shinianjava.memory.chapter.ChapterDigestView chapterHistory) {
            this(messages, context, library, displayed, memory, chapterHistory, Map.of());
        }
        public Input(List<ChatMessage> messages,WritingContext context,Library library,Display displayed,com.shinianjava.agent.context.ConversationMemory.Window memory){this(messages,context,library,displayed,memory,null);}
        public Input(List<ChatMessage> messages,WritingContext context,Library library,Display displayed){this(messages,context,library,displayed,null);}
        public com.shinianjava.agent.context.ConversationMemory.Window memory(){return memory==null?com.shinianjava.agent.context.ConversationMemory.window(messages):memory;}
        public Input { messages=List.copyOf(messages); chapterNotes=Map.copyOf(chapterNotes); }
    }
    record Decision(Action action,String quote,String reply,boolean explicitAdoption,boolean hasConditions,
            boolean hasRevisionRequest,Integer restoreVersion) {}
    record Draft(String title,String content,ModelInfo model,List<PlotPlan.Evidence> evidence,String clarification) {
        public Draft(String title,String content,ModelInfo model,List<PlotPlan.Evidence> evidence) {
            this(title,content,model,evidence,null);
        }
        public Draft { evidence = List.copyOf(evidence); }
    }
    Decision interpret(Input input);
    default String replyToDiscussion(Input input, Decision decision) { return decision.reply(); }
    Draft generate(Input input,Decision decision,List<Version> preceding,Version base,int chapterPosition);
}
