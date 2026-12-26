package com.shinianjava.writing.work;

import com.shinianjava.writing.work.storage.InMemoryWorkRepository;
import com.shinianjava.writing.work.storage.WorkRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class WorkService {
    // Spring 注入按 profile 选定的 WorkRepository：文件模式为内存实现，MySQL profile 为 MySqlWorkStore。
    private final WorkRepository repository;

    @Autowired
    public WorkService(WorkRepository repository) {
        this.repository = repository;
    }

    /** 测试/旧调用的无参构造：使用内存仓储，与旧的“文件模式”行为完全一致。 */
    public WorkService() {
        this(new InMemoryWorkRepository());
    }

    public Work getById(String id) {
        return repository.get(id);
    }

    public List<Work> list() {
        return repository.list();
    }

    public Work create(String idea) {
        return repository.create(idea);
    }
}
