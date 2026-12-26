package com.shinianjava.application.memory;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@Profile("mysql")
@RequestMapping("/works/{workId}/chapter-notes")
public final class ChapterNoteController {
    private final ChapterNoteService notes;

    public ChapterNoteController(ChapterNoteService notes) {
        this.notes = notes;
    }

    @GetMapping("/{position}")
    public ChapterNoteService.View inspect(@PathVariable String workId, @PathVariable int position) {
        return notes.inspect(workId, position);
    }

    @PostMapping("/{chapterId}/{version}/retry")
    public Map<String, String> retry(@PathVariable String workId, @PathVariable String chapterId,
                                     @PathVariable int version, @RequestBody ChapterMemoryController.Retry request) {
        return Map.of("outcome", notes.retry(workId, chapterId, version, request.operationId()));
    }
}
