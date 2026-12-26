package com.shinianjava.writing.snapshot;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

@Component
public class FileWritingSnapshotStore implements WritingSnapshotStore {
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path snapshotFile;

    public FileWritingSnapshotStore(
            @Value("${storage.snapshot-file:data/writing-snapshot.json}") String file
    ) {
        this.snapshotFile = Path.of(file);
    }

    @Override
    public WritingSnapshot load() throws IOException {
        if (!Files.exists(snapshotFile)) {
            return new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
        }
        return mapper.readValue(Files.readString(snapshotFile), WritingSnapshot.class);
    }

    @Override
    public void save(WritingSnapshot snapshot) throws IOException {
        Path target = snapshotFile.toAbsolutePath();
        Path directory = target.getParent();
        Files.createDirectories(directory);
        String json = mapper.writerWithDefaultPrettyPrinter()
                .writeValueAsString(snapshot);
        Path temporary = Files.createTempFile(directory, "writing-", ".tmp");
        try {
            writeTemporaryFile(temporary, json);
            Files.move(temporary, target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

    protected void writeTemporaryFile(Path temporary, String json) throws IOException {
        Files.writeString(temporary, json);
    }
}
