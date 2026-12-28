package com.shinianjava.writing.work.storage;

import com.shinianjava.writing.work.Work;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 文件模式（无数据库）下的作品仓储：内存实现，支持软删除（deleted 集合标记，get/list 过滤）。
 * MySQL profile 下不注册，改由 {@link MySqlWorkStore} 提供实现。
 */
@Service
@Profile("!mysql")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "storage.persistence", havingValue = "memory", matchIfMissing = true)
public class InMemoryWorkRepository implements WorkRepository {

    private final Map<String, Work> works = new HashMap<>();
    private final Set<String> deleted = new HashSet<>();

    @Override
    public synchronized Work get(String id) {
        if (deleted.contains(id)) return null;
        return works.get(id);
    }

    @Override
    public synchronized List<Work> list() {
        return works.values().stream().filter(work -> !deleted.contains(work.id()))
                .sorted(Comparator.comparing(Work::id)).toList();
    }

    @Override
    public synchronized Work create(String idea) {
        String id = UUID.randomUUID().toString();
        Work work = new Work(id, idea);
        works.put(id, work);
        return work;
    }

    @Override
    public synchronized void delete(String id) {
        if (works.containsKey(id)) deleted.add(id);
    }
}
