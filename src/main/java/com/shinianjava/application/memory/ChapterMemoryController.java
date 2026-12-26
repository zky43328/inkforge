package com.shinianjava.application.memory;
import com.shinianjava.memory.chapter.ChapterDigestView;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
@RestController @Profile("mysql")
@RequestMapping("/works/{workId}/chapter-memory")
public final class ChapterMemoryController {
 private final ChapterMemoryService memory;
 public ChapterMemoryController(ChapterMemoryService memory){this.memory=memory;}
 public record Retry(String operationId){}
 @GetMapping public ChapterDigestView read(@PathVariable String workId){return memory.read(workId);}
 @PostMapping("/process") public ChapterMemoryService.Result process(@PathVariable String workId){return memory.process(workId,null,0,null,false);}
 @PostMapping("/{chapterId}/{version}/retry") public ChapterMemoryService.Result retry(@PathVariable String workId,@PathVariable String chapterId,@PathVariable int version,@RequestBody Retry request){return memory.process(workId,chapterId,version,request.operationId(),true);}
}
