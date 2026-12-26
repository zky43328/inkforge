package com.shinianjava.application.outline.trace;

import com.shinianjava.application.outline.OutlineConversationReviewService;
import com.shinianjava.evaluation.outline.*;
import com.shinianjava.runtime.routing.OutlineRoutingTrace;
import com.shinianjava.runtime.routing.OutlineRoutingSummary;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 本地调试入口。查询沿用资源归属检查；回放不要求已恢复作品，也不持有写稿入口。 */
@RestController
public final class OutlineRoutingTraceController {
    private final OutlineConversationReviewService service;
    private final OutlineRoutingReplay replay = new OutlineRoutingReplay();
    public OutlineRoutingTraceController(OutlineConversationReviewService service) { this.service = service; }

    @GetMapping("/works/{workId}/conversations/{conversationId}/outline-routing-traces/{traceId}")
    public ResponseEntity<OutlineRoutingTrace> trace(@PathVariable String workId, @PathVariable String conversationId,
                                                   @PathVariable String traceId) {
        return noStore(service.routingTrace(workId, conversationId, traceId));
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/outline-routing-operations/{operationId}/trace")
    public ResponseEntity<OutlineRoutingTrace> operation(@PathVariable String workId, @PathVariable String conversationId,
                                                       @PathVariable String operationId) {
        return noStore(service.routingTraceForOperation(workId, conversationId, operationId));
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/outline-routing-traces/{traceId}/sample")
    public ResponseEntity<OutlineRoutingReplaySample> sample(@PathVariable String workId, @PathVariable String conversationId,
                                                           @PathVariable String traceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=outline-routing-sample.json")
                .body(service.routingSample(workId, conversationId, traceId));
    }
    @PostMapping(value = "/outline-routing-replay", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OutlineRoutingReplay.Result> replay(@RequestBody String json) {
        try { return noStore(replay.replay(OutlineRoutingReplay.readSample(json))); }
        catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "回放样本无效或版本不受支持");
        }
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/outline-routing-summary")
    public ResponseEntity<OutlineRoutingSummary> summary(@PathVariable String workId, @PathVariable String conversationId) {
        return noStore(service.routingSummary(workId, conversationId));
    }
    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
