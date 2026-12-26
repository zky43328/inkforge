package com.shinianjava.conversation.controller;

import com.shinianjava.application.discussion.WorkReplyService;
import com.shinianjava.conversation.model.ChatMessage;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
public class WorkReplyController {

    private final WorkReplyService replyService;

    public WorkReplyController(WorkReplyService replyService) {
        this.replyService = replyService;
    }

    @PostMapping("/works/{workId}/conversations/{conversationId}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatMessage reply(@PathVariable("workId") String workId,
                             @PathVariable("conversationId") String conversationId)
            throws IOException, InterruptedException {
        return replyService.reply(workId, conversationId);
    }
}
