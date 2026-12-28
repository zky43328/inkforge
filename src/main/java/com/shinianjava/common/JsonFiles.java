package com.shinianjava.common;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 轻量 JSON 文件读写（读取；原子写：写临时文件再替换，防写坏）。 */
public final class JsonFiles {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private JsonFiles() {}

    public static <T> T read(Path path, Class<T> type) {
        try {
            if (path == null || !Files.exists(path)) return null;
            String text = Files.readString(path);
            if (text.isBlank()) return null;
            return MAPPER.readValue(text, type);
        } catch (IOException e) {
            throw new IllegalStateException("读取 JSON 失败：" + path, e);
        }
    }

    public static void writeAtomic(Path path, Object value) {
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, MAPPER.writeValueAsString(value));
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("写入 JSON 失败：" + path, e);
        }
    }
}
