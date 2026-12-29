package com.shinianjava.application.studio;

import com.shinianjava.application.studio.StudioCapabilityService.*;
import com.shinianjava.common.web.ApiError;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public final class StudioCapabilityController {
    private final StudioCapabilityService capabilities;

    public StudioCapabilityController(StudioCapabilityService capabilities) {
        this.capabilities = capabilities;
    }

    @GetMapping("/api/studio/capabilities")
    public ResponseEntity<Catalog> catalog() { return ok(capabilities.catalog()); }

    @PutMapping(path = "/api/studio/skills", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Catalog> saveSkill(@RequestBody CustomSkill input) {
        return ok(capabilities.saveSkill(input));
    }

    @PostMapping(path = "/api/studio/mcp/probe", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Server> probe(@RequestBody ServerInput input) { return ok(capabilities.probe(input)); }

    @PutMapping(path = "/api/studio/mcp", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Catalog> saveServer(@RequestBody ServerInput input) {
        return ok(capabilities.saveServer(input));
    }

    @DeleteMapping("/api/studio/skills/{id}")
    public ResponseEntity<Catalog> deleteSkill(@PathVariable String id) {
        return ok(capabilities.deleteSkill(id));
    }

    @DeleteMapping("/api/studio/mcp/{id}")
    public ResponseEntity<Catalog> deleteServer(@PathVariable String id) {
        return ok(capabilities.deleteServer(id));
    }

    @GetMapping("/works/{workId}/capabilities")
    public ResponseEntity<WorkOptions> options(@PathVariable String workId) {
        return ok(capabilities.options(workId));
    }

    @PutMapping(path = "/works/{workId}/capabilities", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<WorkOptions> setOptions(@PathVariable String workId, @RequestBody WorkOptions input) {
        return ok(capabilities.setOptions(workId, input));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> handle(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(new ApiError("CAPABILITY_REQUEST_FAILED", failure.getReason()));
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
