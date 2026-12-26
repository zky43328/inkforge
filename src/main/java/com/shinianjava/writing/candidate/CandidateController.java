package com.shinianjava.writing.candidate;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

@RestController
public class CandidateController {

    private final CandidateService candidateService;
    public CandidateController(CandidateService candidateService) {
        this.candidateService = candidateService;
    }

    @PostMapping("/stories/{storyId}/candidates")
    @ResponseStatus(HttpStatus.CREATED)
    public StoryCandidate create(
            @PathVariable("storyId") String storyId,
            @RequestBody CreateCandidateRequest request
    ) throws IOException {
        if(request.title() ==null || request.title().isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "候选标题不能为空");

        }

        if(request.content() ==null || request.content().isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "候选正文不能为空");

        }

        StoryCandidate candidate = candidateService.create(
                storyId,
                request.title(),
                request.content()
        );

        if(candidate == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }

        return candidate;
    }

    // 查询候选接口
    @GetMapping("/candidates/{id}")
    public StoryCandidate getCandidate(@PathVariable("id") String id){
        StoryCandidate candidate = candidateService.getById(id);

        if(candidate == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "候选不存在");
        }
        return candidate;
    }

    // 拒绝候选接口
    @PostMapping("/candidates/{id}/reject")
    public StoryCandidate reject(@PathVariable("id") String id) throws IOException {
        StoryCandidate rejected;

        try {
            rejected = candidateService.reject(id);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, // 409,表示请求与资源当前的状态冲突
                    e.getMessage(),
                    e
            );
        }

        if (rejected == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "候选不存在"
            );
        }

        return rejected;
    }

    // 接受候选接口
    @PostMapping("/candidates/{id}/accept")
    public StoryCandidate accept(@PathVariable("id") String id) throws IOException {
        StoryCandidate accepted;

        try {
            accepted = candidateService.accept(id);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    e.getMessage(),
                    e
            );
        }

        if (accepted == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "候选不存在"
            );
        }

        return accepted;
    }

    // 审阅数据
    @GetMapping("/candidates/{id}/review")
    public CandidateReview getReview(@PathVariable("id") String id) {
        CandidateReview review;

        try {
            review = candidateService.getReview(id);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    e.getMessage(),
                    e
            );
        }

        if (review == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "候选不存在"
            );
        }

        return review;
    }

    // 创建合并候选接口
    @PostMapping("/candidates/{id}/merge")
    @ResponseStatus(HttpStatus.CREATED)
    public StoryCandidate createMergedCandidate(
            @PathVariable("id") String id,
            @RequestBody CreateMergedCandidateRequest request
    ) throws IOException{
        if (request.expectedVersion() < 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "基稿版本必须大于零"
            );
        }

        if (request.title() == null || request.title().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "合并标题不能为空"
            );
        }

        if (request.content() == null || request.content().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "合并正文不能为空"
            );
        }

        StoryCandidate merged;

        try {
            merged = candidateService.createMergedCandidate(
                    id,
                    request.expectedVersion(),
                    request.title(),
                    request.content()
            );
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    e.getMessage(),
                    e
            );
        }

        if (merged == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "原候选不存在"
            );
        }

        return merged;
    }
}
