package com.shinianjava.agent.routing.studio;

import com.shinianjava.application.publication.PublicationSetup;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.outline.OutlineVersion;
import java.util.List;

/** Selects a domain only; the existing domain interpreters and policies authorize mutations. */
@FunctionalInterface
public interface StudioIntentInterpreter {
    Decision interpret(Input input);
    enum Route { OUTLINE_REVIEW, PLATFORM_SELECTION, CHAPTER, MANUSCRIPT, MEMORY, CHAT }
    record Decision(Route route, String quote, String reply) {}
    record Input(List<ChatMessage> messages, OutlineVersion displayedOutline, PublicationSetup publication,
            com.shinianjava.writing.chapter.ChapterModels.Directory chapterLibrary,com.shinianjava.writing.chapter.ChapterModels.Display displayedChapter,com.shinianjava.agent.context.ConversationMemory.Window memory,com.shinianjava.application.memory.MemoryTurnInterpreter.Pending pendingMemoryCorrection) {
        public Input(List<ChatMessage> messages,OutlineVersion outline,PublicationSetup publication,com.shinianjava.writing.chapter.ChapterModels.Directory library,com.shinianjava.writing.chapter.ChapterModels.Display display,com.shinianjava.agent.context.ConversationMemory.Window memory){this(messages,outline,publication,library,display,memory,null);}
        public Input(List<ChatMessage> messages,OutlineVersion outline,PublicationSetup publication,com.shinianjava.writing.chapter.ChapterModels.Directory library,com.shinianjava.writing.chapter.ChapterModels.Display display){this(messages,outline,publication,library,display,null);}
        public com.shinianjava.agent.context.ConversationMemory.Window memory(){return memory==null?com.shinianjava.agent.context.ConversationMemory.window(messages):memory;}
        public Input(List<ChatMessage> messages,OutlineVersion outline,PublicationSetup publication){this(messages,outline,publication,null,null);}
        public Input { messages=List.copyOf(messages); }
    }
}
