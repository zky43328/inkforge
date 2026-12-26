package com.shinianjava.application.studio;

import com.shinianjava.application.publication.PublicationSetup;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.runtime.tool.ToolRunTrace;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.chapter.PlotProgress;
import java.util.List;

public record StudioTurnResult(String operationId,String outcome,String stage,List<ChatMessage> messages,
        List<OutlineVersion> outlines,PublicationSetup publication,boolean canContinue,Error error,
        com.shinianjava.writing.chapter.ChapterModels.Library chapterLibrary, ToolRunTrace dialogueTrace,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String focus) {
    public StudioTurnResult(String operationId,String outcome,String stage,List<ChatMessage> messages,List<OutlineVersion> outlines,
            PublicationSetup publication,boolean canContinue,Error error){this(operationId,outcome,stage,messages,outlines,publication,canContinue,error,null,null,null);}
    public StudioTurnResult { messages=List.copyOf(messages);outlines=List.copyOf(outlines); }
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public PlotProgress progress() {
        if (chapterLibrary == null || publication == null || publication.basis() == null) return null;
        var basis = publication.basis();
        return outlines.stream().filter(o -> Integer.valueOf(o.version()).equals(basis.acceptedOutlineVersion()))
                .findFirst().map(o -> PlotProgress.from(o, chapterLibrary, basis.requirementVersion(), basis.selectionRevision()))
                .orElse(null);
    }
    public record Error(String code,String message,String stage,String detail) {
        public Error(String code,String message) { this(code,message,null,null); }
    }
}
