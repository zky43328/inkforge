package com.shinianjava.writing.work.storage;

import com.shinianjava.writing.work.Work;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 文件模式（无数据库）下的作品仓储：与旧 {@code WorkService} 内的内存 Map 行为完全一致。
 * MySQL profile 下不注册，改由 {@link MySqlWorkStore} 提供实现。
 */
@Service
@Profile("!mysql")
public class InMemoryWorkRepository implements WorkRepository {

    private final Map<String, Work> works = new HashMap<>();

    @Override
    public synchronized Work get(String id) {
        return works.get(id);
    }

    @Override
    public synchronized List<Work> list() {
        return works.values().stream().sorted(Comparator.comparing(Work::id)).toList();
    }

    @Override
    public synchronized Work create(String idea) {
        String id = UUID.randomUUID().toString();
        Work work = new Work(id, idea);
        works.put(id, work);
        return work;
    }
}
