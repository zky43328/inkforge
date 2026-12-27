package com.shinianjava.writing.work.storage;

import com.shinianjava.writing.work.Work;

import java.util.List;

/**
 * 作品仓储契约。
 *
 * <p>让 {@code WorkService} 只依赖存储接口，由 Spring 按 profile 注入内存实现（文件模式）
 * 或 MySQL 实现，从而去掉 service 里的 {@code if(database!=null)} 双写。</p>
 */
public interface WorkRepository {

    Work get(String id);

    List<Work> list();

    Work create(String idea);

    /** 软删除作品。 */
    void delete(String id);
}
