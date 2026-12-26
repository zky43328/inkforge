package com.shinianjava.application.persistence;

import com.shinianjava.writing.work.storage.WorkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.function.Supplier;

/** Short SQL-only boundary. Callers must never invoke a model inside the supplied commit. */
@Service @Profile("mysql")
public class MySqlCommitBoundary implements WorkCommitBoundary {
    private final WorkMapper works;
    private final MySqlRuntimeLease lease;
    public MySqlCommitBoundary(WorkMapper works,MySqlRuntimeLease lease){this.works=works;this.lease=lease;}
    @Transactional(rollbackFor=Exception.class)
    @Override
    public <T> T inWork(String work,Supplier<T> commit) {
        lease.requireAlive();
        if(works.lock(work)==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        return commit.get();
    }
}
