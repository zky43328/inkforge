package com.shinianjava.writing.candidate.storage;

import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.candidate.StoryCandidate;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

@Deprecated(forRemoval = false)
public class FileCandidateStore implements CandidateStore {

    private final ObjectMapper  mapper = new ObjectMapper();
    private final Path file;

    public FileCandidateStore(@Value("${storage.candidates-file:data/candidates.json}")
                              String file) {
        this.file = Path.of(file);
    }

    @Override
    public Map<String, StoryCandidate> load() throws IOException{
        if(!Files.exists(file)){
            return new HashMap<>();
        }

        String json =Files.readString(file);
        return mapper.readValue(json, new TypeReference<Map<String, StoryCandidate>>() {});
    }

    @Override
    public void save(Map<String, StoryCandidate> candidates) throws IOException{
        Path target = file.toAbsolutePath();
        Path directory = target.getParent();

        Files.createDirectories(directory);

        String json = mapper.writerWithDefaultPrettyPrinter()
                .writeValueAsString(candidates);

        Path temporary = Files.createTempFile(
                directory, "candidates-", ".tmp"
        );

        try {
            Files.writeString(temporary, json);

            Files.move(
                    temporary,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

}
