package com.shinianjava.writing.work.storage;

import com.shinianjava.common.JsonFiles;
import com.shinianjava.writing.work.Work;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 文件模式「持久化」作品仓储：把作品落到 {@code data/works.json}，重启不丢。
 * 仅在 {@code storage.persistence=file} 时启用；默认（memory）仍用 {@link InMemoryWorkRepository}。
 */
@Service
@Profile("!mysql")
@ConditionalOnProperty(name = "storage.persistence", havingValue = "file")
public class FileWorkRepository implements WorkRepository {

    static final class Data {
        public List<Item> works = new ArrayList<>();
        public Set<String> deleted = new LinkedHashSet<>();
    }

    static final class Item {
        public String id;
        public String idea;

        Item() {}

        Item(String id, String idea) {
            this.id = id;
            this.idea = idea;
        }
    }

    private final Path path;
    private final Data data;

    public FileWorkRepository(@Value("${storage.works-file:data/works.json}") String file) {
        this.path = Path.of(file);
        Data loaded = JsonFiles.read(path, Data.class);
        this.data = loaded == null ? new Data() : loaded;
        if (data.works == null) data.works = new ArrayList<>();
        if (data.deleted == null) data.deleted = new LinkedHashSet<>();
    }

    @Override
    public synchronized Work get(String id) {
        if (data.deleted.contains(id)) return null;
        return data.works.stream().filter(w -> w.id.equals(id))
                .map(w -> new Work(w.id, w.idea)).findFirst().orElse(null);
    }

    @Override
    public synchronized List<Work> list() {
        return data.works.stream().filter(w -> !data.deleted.contains(w.id))
                .sorted((a, b) -> a.id.compareTo(b.id))
                .map(w -> new Work(w.id, w.idea)).toList();
    }

    @Override
    public synchronized Work create(String idea) {
        String id = UUID.randomUUID().toString();
        data.works.add(new Item(id, idea));
        JsonFiles.writeAtomic(path, data);
        return new Work(id, idea);
    }

    @Override
    public synchronized void delete(String id) {
        boolean exists = data.works.stream().anyMatch(w -> w.id.equals(id));
        if (exists && data.deleted.add(id)) JsonFiles.writeAtomic(path, data);
    }
}
