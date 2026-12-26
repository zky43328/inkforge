package com.shinianjava.application.outline.question;

import com.shinianjava.agent.harness.ToolRunFailure;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
public class OutlineQuestionController {
    private final OutlineQuestionService service;
    public OutlineQuestionController(OutlineQuestionService service){this.service=service;}
    @PostMapping("/works/{workId}/conversations/{conversationId}/outline-questions")
    public OutlineQuestionService.Response ask(@PathVariable String workId,@PathVariable String conversationId,@RequestBody JsonNode body){
        if(!body.isObject()||body.size()!=2||!body.path("question").isTextual()||!body.has("expectedAcceptedVersion"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"必须提供question与expectedAcceptedVersion");
        var version=body.path("expectedAcceptedVersion");
        if(!version.isNull()&&(!version.isIntegralNumber()||!version.canConvertToInt()||version.asInt()<=0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"采用版本必须为正整数或显式null");
        return service.ask(workId,conversationId,new OutlineQuestionService.Question(body.path("question").asString(),version.isNull()?null:version.asInt()));
    }
    @ExceptionHandler(ToolRunFailure.class)
    public ResponseEntity<OutlineQuestionService.Response> failed(ToolRunFailure failure){
        return ResponseEntity.status(failure.status()).body(OutlineQuestionService.failure(failure));
    }
}
