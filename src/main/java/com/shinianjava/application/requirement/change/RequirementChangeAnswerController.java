package com.shinianjava.application.requirement.change;

import org.springframework.web.bind.annotation.*;

@RestController
public class RequirementChangeAnswerController{
    private final RequirementChangeAnswerService service;
    public RequirementChangeAnswerController(RequirementChangeAnswerService service){this.service=service;}
    @PostMapping("/works/{workId}/conversations/{conversationId}/requirement-change-answers")
    public RequirementChangeAnswerResult answer(@PathVariable String workId,@PathVariable String conversationId,
            @RequestBody RequirementChangeAnswerRequest request){
        return service.answer(workId,conversationId,request);
    }
}
