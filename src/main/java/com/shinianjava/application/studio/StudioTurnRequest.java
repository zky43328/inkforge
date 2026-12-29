package com.shinianjava.application.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.shinianjava.agent.context.StudioTurnResources.ReferenceId;
import com.shinianjava.writing.chapter.ChapterModels.Display;

/** One author utterance. Domain/mode is deliberately not accepted from the browser. */
public record StudioTurnRequest(String operationId,String content,Integer expectedMessageCount,Integer displayedOutlineVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL) Display displayedChapter,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReferenceId reference) {
    public StudioTurnRequest(String operationId,String content,Integer expectedMessageCount,Integer displayedOutlineVersion){
        this(operationId,content,expectedMessageCount,displayedOutlineVersion,null,null);
    }
    public StudioTurnRequest(String operationId,String content,Integer expectedMessageCount,Integer displayedOutlineVersion,Display displayedChapter){
        this(operationId,content,expectedMessageCount,displayedOutlineVersion,displayedChapter,null);
    }
}
