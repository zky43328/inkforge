package com.shinianjava.application.discussion.creation;

import org.springframework.web.bind.annotation.*;

@RestController
public class CreativeTurnController {
    private final CreativeTurnService service;
    public CreativeTurnController(CreativeTurnService service) { this.service = service; }
    @PostMapping("/works/{workId}/conversations/{conversationId}/creative-turns")
    public CreativeTurnResult advance(@PathVariable String workId, @PathVariable String conversationId,
                                      @RequestBody CreativeTurnRequest request) {
        return service.advance(workId, conversationId, request);
    }
}
