package com.shinianjava.application.memory;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@Profile("mysql")
@RequestMapping("/works/{workId}/chapter-knowledge")
public final class ChapterKnowledgeController {
    private final ChapterKnowledgeService knowledge;

    public ChapterKnowledgeController(ChapterKnowledgeService knowledge) {
        this.knowledge = knowledge;
    }

    @GetMapping
    public ChapterKnowledgeService.View read(@PathVariable String workId) {
        return knowledge.read(workId);
    }

    @GetMapping("/characters/{characterId}")
    public ChapterKnowledgeService.CharacterView readCharacter(@PathVariable String workId, @PathVariable String characterId) {
        return knowledge.readCharacter(workId, characterId);
    }

    @PostMapping("/{chapterId}/{version}/process")
    public Map<String, String> process(@PathVariable String workId, @PathVariable String chapterId,
                                       @PathVariable int version, @RequestBody ChapterMemoryController.Retry request) {
        return Map.of("outcome", knowledge.process(workId, chapterId, version, request.operationId()));
    }
}
