package com.shinianjava.writing.work;

import com.shinianjava.writing.work.storage.InMemoryWorkRepository;
import com.shinianjava.writing.work.storage.WorkRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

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

    /** 软删除作品；不存在或已删除返回 404。删除后其会话/内容随作品不可达（会话归属校验会要求作品存在）。 */
    public void delete(String id) {
        if (repository.get(id) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }
        repository.delete(id);
    }
}
