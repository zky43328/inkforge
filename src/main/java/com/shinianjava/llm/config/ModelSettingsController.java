package com.shinianjava.llm.config;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/model-settings")
public final class ModelSettingsController {
    private static final JsonMapper JSON=JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final ModelSettingsService settings;
    public ModelSettingsController(ModelSettingsService settings){this.settings=settings;}
    @GetMapping public ResponseEntity<ModelSettingsService.View> read(){return response(settings.read());}
    @GetMapping("/profiles") public ResponseEntity<ModelSettingsService.Catalog> catalog(){return response(settings.catalog());}
    @PostMapping("/profiles") public ResponseEntity<ModelSettingsService.Catalog> save(@RequestBody String raw){
        try {
            var n=JSON.readTree(raw);
            if(n==null || !n.isObject() || n.size()!=5 || !validRevision(n)
                    || !n.has("profileId") || !(n.get("profileId").isNull() || n.get("profileId").isTextual())
                    || !n.path("profile").isObject() || !n.path("apiKeyEnv").isTextual()
                    || !n.has("apiKey") || !(n.get("apiKey").isNull() || n.get("apiKey").isTextual()))throw new IllegalArgumentException();
            return response(settings.save(JSON.treeToValue(n,ModelSettingsService.Save.class)));
        } catch(tools.jackson.core.JacksonException | IllegalArgumentException e) {throw invalid();}
    }
    @PostMapping("/profiles/{id}/activate") public ResponseEntity<ModelSettingsService.Catalog> activate(
            @PathVariable String id,@RequestBody String raw){return response(settings.activate(id,revision(raw)));}
    @DeleteMapping("/profiles/{id}") public ResponseEntity<ModelSettingsService.Catalog> delete(
            @PathVariable String id,@RequestBody String raw){return response(settings.delete(id,revision(raw)));}
    private static boolean validRevision(tools.jackson.databind.JsonNode n) {
        return n.path("expectedRevision").isIntegralNumber() && n.path("expectedRevision").canConvertToLong()
                && n.path("expectedRevision").asLong()>=0;
    }
    private static long revision(String raw) {
        try {
            var n=JSON.readTree(raw);
            if(n==null || !n.isObject() || n.size()!=1 || !validRevision(n))throw new IllegalArgumentException();
            return n.path("expectedRevision").asLong();
        }catch(tools.jackson.core.JacksonException | IllegalArgumentException e){throw invalid();}
    }
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "模型配置无效，请检查地址、模型名、超时和协议选项");}
    @PutMapping public ResponseEntity<ModelSettingsService.View> update(@RequestBody String raw){
        try {
            var n=JSON.readTree(raw);
            if(n==null || !n.isObject() || n.size()!=4 || !n.path("expectedRevision").isIntegralNumber()
                    || !n.path("expectedRevision").canConvertToLong() || n.path("expectedRevision").asLong()<0
                    || !n.path("profile").isObject() || !n.path("apiKeyEnv").isTextual()
                    || !n.has("apiKey") || !(n.get("apiKey").isNull() || n.get("apiKey").isTextual()))throw new IllegalArgumentException();
            return response(settings.update(JSON.treeToValue(n,ModelSettingsService.Update.class)));
        } catch(tools.jackson.core.JacksonException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"模型配置无效，请检查地址、模型名、超时和协议选项");
        }
    }
    private static <T> ResponseEntity<T> response(T view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
