package com.shinianjava.application.outline.generation;

import com.shinianjava.writing.outline.OutlineVersion;
import org.springframework.web.bind.annotation.*;

@RestController
public class FirstOutlineGenerationController {
    private final FirstOutlineGenerationService service;
    public FirstOutlineGenerationController(FirstOutlineGenerationService service) { this.service = service; }

    @PostMapping("/works/{workId}/conversations/{conversationId}/outline-generation")
    public OutlineVersion generate(@PathVariable String workId, @PathVariable String conversationId,
                                   @RequestBody GenerateFirstOutlineRequest request) {
        return service.generate(workId, conversationId, request);
    }
}
