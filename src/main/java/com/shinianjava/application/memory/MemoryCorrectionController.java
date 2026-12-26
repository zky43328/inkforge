package com.shinianjava.application.memory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import java.util.List;
/** Diagnostic read API; mutations remain in the author-confirmed studio flow. */
@RestController @Profile("mysql")
@RequestMapping("/works/{workId}/memory-corrections")
public final class MemoryCorrectionController {
 private final MemoryCorrectionService service;
 public MemoryCorrectionController(MemoryCorrectionService service){this.service=service;}
 @GetMapping public List<MemoryCorrectionService.Audit> history(@PathVariable String workId,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="10") int limit){return service.history(workId,offset,limit);}
 @GetMapping("/{id}") public MemoryCorrectionService.Audit get(@PathVariable String workId,@PathVariable String id){return service.get(workId,id);}
}
