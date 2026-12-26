package com.shinianjava.application.outline.proposal;

import com.shinianjava.application.outline.OutlineToolTrace;

import com.shinianjava.agent.harness.ToolRunFailure;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
public class OutlineProposalController {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final OutlineProposalService service;
    public OutlineProposalController(OutlineProposalService service){this.service=service;}

    @PostMapping("/works/{workId}/conversations/{conversationId}/outline-proposals")
    public ResponseEntity<OutlineProposalResponse> submit(@PathVariable String workId,@PathVariable String conversationId,
                                                         @RequestBody String raw) {
        return response(service.submit(workId,conversationId,parse(raw)));
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/outline-proposal-operations/{operationId}")
    public ResponseEntity<OutlineProposalResponse> get(@PathVariable String workId,@PathVariable String conversationId,
                                                      @PathVariable String operationId) {
        return response(service.get(workId,conversationId,operationId));
    }
    private static OutlineProposalRequest parse(String raw) {
        try {
            var body=JSON.readTree(raw);
            if(body==null||!body.isObject()||body.size()!=3||!body.path("operationId").isTextual()
                    ||!body.has("targetOutlineVersion")||!integer(body.path("sourceMessageIndex"),0))throw invalid();
            var target=body.path("targetOutlineVersion");
            if(!target.isNull()&&!integer(target,1))throw invalid();
            return new OutlineProposalRequest(body.path("operationId").asString(),body.path("sourceMessageIndex").asInt(),
                    target.isNull()?null:target.asInt());
        }catch(JacksonException e){throw invalid();}
    }
    private static boolean integer(JsonNode value,int minimum) {
        return value.isIntegralNumber()&&value.canConvertToInt()&&value.asInt()>=minimum;
    }
    private static ToolRunFailure invalid(){return new ToolRunFailure(400,"INVALID_REQUEST","REQUEST");}
    @ExceptionHandler(ToolRunFailure.class)
    public ResponseEntity<OutlineProposalResponse> failed(ToolRunFailure failure) {
        return response(OutlineProposalResponse.failure(null,null,null,failure.status(),failure.code(),failure.stage(),OutlineToolTrace.from(failure.trace())));
    }
    private static ResponseEntity<OutlineProposalResponse> response(OutlineProposalResponse value) {
        return ResponseEntity.status(value.httpStatus()).cacheControl(CacheControl.noStore()).body(value);
    }
}
