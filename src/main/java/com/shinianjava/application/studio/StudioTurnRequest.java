package com.shinianjava.application.studio;

/** One author utterance. Domain/mode is deliberately not accepted from the browser. */
public record StudioTurnRequest(String operationId,String content,Integer expectedMessageCount,Integer displayedOutlineVersion,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        com.shinianjava.writing.chapter.ChapterModels.Display displayedChapter) {
    public StudioTurnRequest(String operationId,String content,Integer expectedMessageCount,Integer displayedOutlineVersion){
        this(operationId,content,expectedMessageCount,displayedOutlineVersion,null);
    }
}
