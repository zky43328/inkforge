package com.shinianjava.writing.requirement;

import com.shinianjava.application.requirement.WorkRequirementService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import com.shinianjava.memory.DecisionTimeline;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
public class WorkRequirementController {

    private final WorkRequirementService requirementService;

    public WorkRequirementController(WorkRequirementService requirementService) {
        this.requirementService = requirementService;
    }

    @PutMapping("/works/{workId}/requirements/{key}")
    public WorkRequirement confirm(@PathVariable("workId") String workId,
                                   @PathVariable("key") String key,
                                   @RequestBody ConfirmWorkRequirementRequest request) {
        if (request.sourceConversationId() == null || request.sourceConversationId().isBlank()
                || request.sourceMessageIndex() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供来源会话和消息下标");
        }
        return requirementService.confirm(workId, key, request.value(),
                request.sourceConversationId(), request.sourceMessageIndex());
    }

    @GetMapping("/works/{workId}/requirements/{key}/history")
    public List<DecisionTimeline.Change> history(@PathVariable("workId") String workId,
            @PathVariable("key") String key,
            @RequestParam(name = "throughVersion", defaultValue = "9223372036854775807") long throughVersion,
            @RequestParam(name = "limit", defaultValue = "10") int limit) {
        return requirementService.decisionHistory(workId, key, throughVersion, limit);
    }

    @GetMapping("/works/{workId}/requirements")
    public List<WorkRequirement> getRequirements(@PathVariable("workId") String workId) {
        return requirementService.getRequirements(workId);
    }
}
