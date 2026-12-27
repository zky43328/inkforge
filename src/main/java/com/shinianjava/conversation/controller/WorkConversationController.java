package com.shinianjava.conversation.controller;

import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.dto.CreateMessageRequest;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@RestController
public class WorkConversationController {

    private final WorkConversationService conversationService;

    public WorkConversationController(WorkConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @GetMapping("/works/{workId}/conversations")
    public List<Conversation> list(@PathVariable String workId) { return conversationService.listForWork(workId); }

    @PostMapping("/works/{workId}/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public Conversation create(@PathVariable("workId") String workId) {
        return conversationService.create(workId);
    }

    @GetMapping("/works/{workId}/conversations/{conversationId}")
    public Conversation getForWork(@PathVariable("workId") String workId,
                                   @PathVariable("conversationId") String conversationId) {
        return conversationService.getForWork(workId, conversationId);
    }

    @PostMapping("/works/{workId}/conversations/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatMessage addUserMessage(@PathVariable("workId") String workId,
                                      @PathVariable("conversationId") String conversationId,
                                      @RequestBody CreateMessageRequest request) {
        return conversationService.addUserMessage(workId, conversationId, request.content());
    }

    @GetMapping("/works/{workId}/conversations/{conversationId}/messages")
    public List<ChatMessage> getMessages(@PathVariable("workId") String workId,
                                         @PathVariable("conversationId") String conversationId) {
        return conversationService.getMessages(workId, conversationId);
    }

    @DeleteMapping("/works/{workId}/conversations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("workId") String workId,
                       @PathVariable("conversationId") String conversationId) {
        conversationService.delete(workId, conversationId);
    }
}
