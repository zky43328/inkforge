package com.shinianjava.application.studio;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/works/{workId}/conversations/{conversationId}")
public class StudioDialogueController {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final StudioDialogueService service;
    public StudioDialogueController(StudioDialogueService service){this.service=service;}
    @GetMapping("/dialogue")
    public ResponseEntity<StudioTurnResult> read(@PathVariable String workId,@PathVariable String conversationId){return ok(service.read(workId,conversationId));}
    @PostMapping("/turns")
    public ResponseEntity<StudioTurnResult> turn(@PathVariable String workId,@PathVariable String conversationId,@RequestBody String raw){
        try {
            var n=JSON.readTree(raw);
            if(n==null || !n.isObject() || !(n.size()==4||n.size()==5&&n.has("displayedChapter")) || !n.path("operationId").isTextual() || !n.path("content").isTextual()
                    || !n.path("expectedMessageCount").isIntegralNumber() || !n.path("expectedMessageCount").canConvertToInt()
                    || !n.has("displayedOutlineVersion") || !(n.get("displayedOutlineVersion").isNull()
                    || n.get("displayedOutlineVersion").isIntegralNumber() && n.get("displayedOutlineVersion").canConvertToInt()))throw invalid();
            com.shinianjava.writing.chapter.ChapterModels.Display chapter=null;
            if(n.has("displayedChapter")&&!n.get("displayedChapter").isNull()){
                var c=n.get("displayedChapter");
                if(!c.isObject()||c.size()!=3||!c.has("chapterId")||!c.has("version")||!c.path("revision").isIntegralNumber()
                        ||!c.path("revision").canConvertToLong()||c.path("revision").asLong()<0)throw invalid();
                if(c.get("chapterId").isNull()!=c.get("version").isNull())throw invalid();
                if(!c.get("chapterId").isNull()&&(!c.get("chapterId").isTextual()||c.get("chapterId").asString().isBlank()
                        ||!c.get("version").isIntegralNumber()||!c.get("version").canConvertToInt()||c.get("version").asInt()<1))throw invalid();
                chapter=new com.shinianjava.writing.chapter.ChapterModels.Display(c.get("chapterId").isNull()?null:c.get("chapterId").asString(),
                        c.get("version").isNull()?null:c.get("version").asInt(),c.get("revision").asLong());
            }
            return ok(service.turn(workId,conversationId,new StudioTurnRequest(n.get("operationId").asString(),n.get("content").asString(),
                    n.get("expectedMessageCount").asInt(),n.get("displayedOutlineVersion").isNull()?null:n.get("displayedOutlineVersion").asInt(),chapter)));
        } catch(tools.jackson.core.JacksonException e){throw invalid();}
    }
    @GetMapping("/turns/{operationId}")
    public ResponseEntity<StudioTurnResult> get(@PathVariable String workId,@PathVariable String conversationId,@PathVariable String operationId){return ok(service.get(workId,conversationId,operationId));}
    @PostMapping("/turns/{operationId}/continue")
    public ResponseEntity<StudioTurnResult> resume(@PathVariable String workId,@PathVariable String conversationId,@PathVariable String operationId){return ok(service.continueSaved(workId,conversationId,operationId));}
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"对话请求结构无效");}
    private static <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
}
