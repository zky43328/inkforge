package com.shinianjava.llm.config;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Local catalog schema deliberately excludes credentials. */
public final class ModelSettingsFile {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final Path path;
    public record Entry(String id, ModelProfile profile, String apiKeyEnv) {}
    public record Document(int schemaVersion, long revision, String activeProfileId, List<Entry> profiles) {}
    public ModelSettingsFile(Path path) { this.path = path.toAbsolutePath().normalize(); }
    public Document load() {
        if (!Files.exists(path)) return null;
        try {
            if (Files.size(path) > 1048576) throw new IOException();
            var document=JSON.readValue(Files.readString(path), Document.class);
            if(document==null)throw new IOException();
            return document;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("本机模型配置文件无法读取，请检查后再启动；不会覆盖原文件");
        }
    }
    public void save(Document document) {
        Path temp = null;
        try {
            Files.createDirectories(path.getParent());
            temp = Files.createTempFile(path.getParent(), "model-profiles-", ".tmp");
            Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(document));
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "模型配置文件未能保存，本次修改未生效，请检查本机文件权限");
        } finally {
            if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
        }
    }
}
