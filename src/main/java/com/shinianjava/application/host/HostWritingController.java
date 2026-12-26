package com.shinianjava.application.host;

import com.shinianjava.application.host.HostModels.*;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@RestController @Profile("mysql")
@RequestMapping("/works/{work}/conversations/{conversation}/host")
@ConditionalOnProperty(name="agent.host.enabled",havingValue="true")
public class HostWritingController {
    private final HostWritingService service;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    public HostWritingController(HostWritingService service){this.service=service;}
    @GetMapping
    public ResponseEntity<Context> read(@PathVariable String work,@PathVariable String conversation,HttpServletRequest request) {
        local(request);return ok(service.read(work,conversation));
    }
    @PostMapping("/commands")
    public ResponseEntity<Receipt> command(@PathVariable String work,@PathVariable String conversation,
                                           @RequestBody String body,HttpServletRequest request) {
        local(request);
        if(body.length()>150000)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"提交内容过大");
        Command command;
        try { command=JSON.readValue(body,Command.class); }
        catch(Exception failure){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请求不是有效的工具命令 JSON");}
        return ok(service.execute(work,conversation,command));
    }
    @GetMapping("/commands/{id}")
    public ResponseEntity<Receipt> receipt(@PathVariable String work,@PathVariable String conversation,
                                          @PathVariable String id,HttpServletRequest request) {
        local(request);return ok(service.get(work,conversation,id));
    }
    // Local Codex tools only. This is not user authentication or a multi-user API.
    private static void local(HttpServletRequest request) {
        if(!java.util.Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr())
                || request.getHeader("Origin")!=null
                || request.getHeader("Sec-Fetch-Site")!=null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"此接口仅供本机工具调用");
    }
    private static <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> error(ResponseStatusException failure){return ResponseEntity.status(failure.getStatusCode())
            .body(java.util.Map.of("code",failure.getStatusCode().value()==409?"BASIS_OR_OPERATION_CONFLICT":"HOST_COMMAND_FAILED",
                    "message",failure.getReason()==null?"工具请求失败":failure.getReason()));}
}
