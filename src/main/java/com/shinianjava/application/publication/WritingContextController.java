package com.shinianjava.application.publication;

import com.shinianjava.agent.context.WritingContext;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public final class WritingContextController {
    private final WritingContextService service;
    public WritingContextController(WritingContextService service) { this.service = service; }
    @GetMapping("/works/{workId}/conversations/{conversationId}/writing-context")
    public ResponseEntity<WritingContext> preview(@PathVariable String workId, @PathVariable String conversationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.prepare(workId, conversationId));
    }
    @ExceptionHandler(PublicationFailure.class)
    public ResponseEntity<PublicationResult> failed(PublicationFailure failure) {
        return ResponseEntity.status(failure.status()).cacheControl(CacheControl.noStore())
                .body(PublicationResult.failed(null, failure));
    }
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<PublicationResult> resourceFailure(ResponseStatusException failure) {
        int status = failure.getStatusCode().value();
        return failed(new PublicationFailure(status, status == 403 ? "FORBIDDEN" : status == 404 ? "NOT_FOUND" : "BASIS_CHANGED", "RESOURCE"));
    }
}
