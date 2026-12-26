package com.shinianjava.agent.context;

import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import java.util.ArrayList;
import java.util.List;

/** Formal work memory is reconstructed from versioned business state, not inferred from chat. */
public record ChapterMemory(String workId, OutlineVersion acceptedOutline, WorkRequirementSnapshot requirements,
                            WritingContext.Basis basis, List<AdoptedChapter> adoptedChapters) {
    public record AdoptedChapter(String chapterId,int position,int version,Basis basis,boolean currentBasis,
                                 String sourceConversationId,int sourceMessageIndex) {}
    public ChapterMemory { adoptedChapters=List.copyOf(adoptedChapters); }

    public static ChapterMemory from(WritingContext context,Library library) {
        if(context==null) return null;
        var refs=new ArrayList<Ref>();
        var facts=new ArrayList<AdoptedChapter>();
        boolean validPredecessors=true;
        for(var doc:library.chapters()) {
            if(!context.work().id().equals(doc.workId())) throw new IllegalArgumentException("记忆不得跨作品读取章节");
            var version=doc.find(doc.acceptedVersion());
            if(version==null) {validPredecessors=false; continue;}
            var expected=new Basis(context.outline().version(),context.requirements().version(),context.selection().revision(),refs);
            boolean valid=validPredecessors && expected.equals(version.basis());
            facts.add(new AdoptedChapter(doc.id(),doc.position(),version.version(),version.basis(),valid,
                    version.sourceConversationId(),version.sourceMessageIndex()));
            refs.add(new Ref(doc.id(),version.version()));
            validPredecessors=valid && doc.pendingVersion()==null;
        }
        return new ChapterMemory(context.work().id(),context.outline(),context.requirements(),context.basis(),facts);
    }
}
