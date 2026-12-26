package com.shinianjava.writing.outline;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
public class OutlineController {

    private final OutlineVersionService outlineVersionService;
    private com.shinianjava.conversation.service.WorkConversationService conversations;

    @Autowired
    public OutlineController(OutlineVersionService outlines,com.shinianjava.conversation.service.WorkConversationService conversations){this.outlineVersionService=outlines;this.conversations=conversations;}

    public OutlineController(OutlineVersionService outlineVersionService) {
        this.outlineVersionService = outlineVersionService;
    }

    @PostMapping("/works/{workId}/outlines")
    @ResponseStatus(HttpStatus.CREATED)
    public OutlineVersion createPending(
            @PathVariable String workId,
            @RequestBody CreateOutlineRequest request) {
        if (request == null || request.content() == null
                || request.content().isBlank() || request.sourceMessageIndex() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "大纲内容和来源消息下标不能为空");
        }
        if(request.sourceConversationId()!=null){
            var messages=conversations.getMessages(workId,request.sourceConversationId());
            return conversations.commitIfMessagesUnchanged(workId,request.sourceConversationId(),messages,request.sourceMessageIndex(),
                    ()->outlineVersionService.createPending(workId,request.content(),request.sourceMessageIndex()));
        }
        return outlineVersionService.createPending(
                workId, request.content(), request.sourceMessageIndex());
    }

    @GetMapping("/works/{workId}/outlines")
    public List<OutlineVersion> getHistory(@PathVariable String workId) {
        return outlineVersionService.getHistory(workId);
    }

    @GetMapping("/works/{workId}/outlines/current")
    public OutlineVersion getCurrent(@PathVariable String workId) {
        OutlineVersion current = outlineVersionService.getCurrentAccepted(workId);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "当前没有正式大纲");
        }
        return current;
    }

    @PostMapping("/works/{workId}/outlines/{version}/accept")
    public org.springframework.http.ResponseEntity<OutlineVersion> accept(
            @PathVariable String workId,
            @PathVariable int version) {
        var accepted = outlineVersionService.accept(workId, version);
        // Navigation only. Never read platform state, resources or call a model after this save.
        String setup = org.springframework.web.util.UriComponentsBuilder.fromPath("/works/{work}/publication-setup")
                .buildAndExpand(workId).encode().toUriString();
        return org.springframework.http.ResponseEntity.ok().header("Link", "<" + setup + ">; rel=\"next\"")
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(accepted);
    }
}
