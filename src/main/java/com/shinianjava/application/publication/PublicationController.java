package com.shinianjava.application.publication;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@RestController
public class PublicationController {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final PublicationService service;
    public PublicationController(PublicationService service) { this.service = service; }
    @GetMapping("/works/{workId}/publication-setup")
    public ResponseEntity<PublicationSetup> workSetup(@PathVariable String workId) {
        return ok(service.setup(workId, null));
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/publication-setup")
    public ResponseEntity<PublicationSetup> setup(@PathVariable String workId, @PathVariable String conversationId) {
        return ok(service.setup(workId, conversationId));
    }
    @PostMapping("/works/{workId}/conversations/{conversationId}/publication-selections")
    public ResponseEntity<PublicationResult> select(@PathVariable String workId, @PathVariable String conversationId,
                                                   @RequestBody String raw) {
        return result(service.select(workId, conversationId, parse(raw)));
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/publication-selections")
    public ResponseEntity<?> history(@PathVariable String workId, @PathVariable String conversationId) {
        return ok(service.history(workId, conversationId));
    }
    @GetMapping("/works/{workId}/conversations/{conversationId}/publication-selection-operations/{operationId}")
    public ResponseEntity<PublicationResult> get(@PathVariable String workId, @PathVariable String conversationId,
                                               @PathVariable String operationId) {
        return result(service.get(workId, conversationId, operationId));
    }
    private static PublicationRequest parse(String raw) {
        try {
            var body = JSON.readTree(raw);
            if (!fields(body, Set.of("operationId", "expectedOutlineVersion", "expectedRequirementVersion", "expectedSelectionRevision", "input"))
                    || !body.path("operationId").isTextual() || !integer(body.path("expectedOutlineVersion"), 1)
                    || !body.path("expectedOutlineVersion").canConvertToInt()
                    || !integer(body.path("expectedRequirementVersion"), 0) || !integer(body.path("expectedSelectionRevision"), 0)) throw invalid();
            var input = body.path("input");
            if (input.isObject() && "MESSAGE".equals(input.path("type").asString())) {
                if (!fields(input, Set.of("type", "sourceMessageIndex")) || !integer(input.path("sourceMessageIndex"), 0)
                        || !input.path("sourceMessageIndex").canConvertToInt()) throw invalid();
                return new PublicationRequest(body.path("operationId").asString(), body.path("expectedOutlineVersion").asInt(),
                        body.path("expectedRequirementVersion").asLong(), body.path("expectedSelectionRevision").asLong(),
                        new PublicationRequest.Input("MESSAGE", null, input.path("sourceMessageIndex").asInt()));
            }
            if (!fields(input, Set.of("type", "profileId")) || !"OPTION".equals(input.path("type").asString())
                    || !input.path("profileId").isTextual()) throw invalid();
            return new PublicationRequest(body.path("operationId").asString(), body.path("expectedOutlineVersion").asInt(),
                    body.path("expectedRequirementVersion").asLong(), body.path("expectedSelectionRevision").asLong(),
                    new PublicationRequest.Input("OPTION", input.path("profileId").asString(), null));
        } catch (JacksonException failure) { throw invalid(); }
    }
    private static boolean fields(JsonNode node, Set<String> expected) {
        return node != null && node.isObject() && node.size() == expected.size()
                && StreamSupport.stream(node.propertyNames().spliterator(), false).collect(Collectors.toSet()).equals(expected);
    }
    private static boolean integer(JsonNode node, long minimum) {
        return node.isIntegralNumber() && node.canConvertToLong() && node.asLong() >= minimum;
    }
    private static PublicationFailure invalid() { return new PublicationFailure(400, "INVALID_REQUEST", "REQUEST"); }
    private static <T> ResponseEntity<T> ok(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
    private static ResponseEntity<PublicationResult> result(PublicationResult body) {
        return ResponseEntity.status(body.httpStatus()).cacheControl(CacheControl.noStore()).body(body);
    }
    @ExceptionHandler(PublicationFailure.class)
    public ResponseEntity<PublicationResult> failed(PublicationFailure failure) { return result(PublicationResult.failed(null, failure)); }
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<PublicationResult> resourceFailure(ResponseStatusException failure) {
        int status = failure.getStatusCode().value();
        return failed(new PublicationFailure(status, status == 403 ? "FORBIDDEN" : status == 404 ? "NOT_FOUND" : "BASIS_CHANGED", "RESOURCE"));
    }
}
