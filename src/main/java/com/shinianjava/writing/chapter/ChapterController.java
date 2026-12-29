package com.shinianjava.writing.chapter;

import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController @Profile("mysql")
public class ChapterController {
    private final ChapterStore store;
    private final com.shinianjava.application.chapter.ChapterService chapters;
    public ChapterController(ChapterStore store, com.shinianjava.application.chapter.ChapterService chapters){
        this.store=store;this.chapters=chapters;
    }

    public record AdoptRequest(String conversationId, String chapterId, int version) {}

    /** 4b：作者确认采用指定章节版本——“作者点确认才采用”的接口（跳过模型判定）。 */
    @PostMapping("/works/{workId}/chapters/adopt")
    public com.shinianjava.application.chapter.ChapterService.Result adopt(@PathVariable String workId,
            @RequestBody AdoptRequest request) {
        if (request == null || request.conversationId() == null || request.chapterId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要 conversationId、chapterId、version");
        }
        return chapters.adopt(workId, request.conversationId(), request.chapterId(), request.version(),
                "adopt-" + java.util.UUID.randomUUID());
    }

    @GetMapping("/works/{workId}/chapters")
    public List<ChapterModels.Document> list(@PathVariable String workId){return store.read(workId).chapters();}

    @GetMapping("/works/{workId}/manuscript")
    public ResponseEntity<byte[]> download(@PathVariable String workId, @RequestParam long revision,
                                            @RequestParam String format) {
        if (!format.equals("md") && !format.equals("txt")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持 Markdown 和 TXT");
        }
        // read() captures heads and immutable versions under the same work lock. Format after releasing it.
        var library = store.read(workId);
        if (library.revision() != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "正文已更新，请刷新并核对正式全文");
        }
        var manuscript = Manuscript.from(library);
        boolean markdown = format.equals("md");
        String text = markdown ? manuscript.markdown() : manuscript.plainText();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(markdown ? "text/markdown; charset=utf-8" : "text/plain; charset=utf-8"))
                .headers(headers -> headers.setContentDisposition(ContentDisposition.attachment()
                        .filename("拾念-正式全文-r" + revision + "." + format, StandardCharsets.UTF_8).build()))
                .body(text.getBytes(StandardCharsets.UTF_8));
    }
}
