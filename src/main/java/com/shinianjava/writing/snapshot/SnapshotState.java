package com.shinianjava.writing.snapshot;

import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 唯一持有当前 {@link WritingSnapshot} 的共享内核。
 *
 * <p>文件模式下大纲/平台（{@code FileOutlineRepository}）与正文/候选（{@code WritingSnapshotService}）
 * 读写的是同一份快照，因此用本类作为唯一所有者与锁，避免两处各缓存一份 current 导致互相覆盖。</p>
 */
@Component
public class SnapshotState {
    private final WritingSnapshotStore store;
    private WritingSnapshot current;

    public SnapshotState(WritingSnapshotStore store) throws IOException {
        this.store = store;
        this.current = store.load();
    }

    public synchronized WritingSnapshot current() {
        return current;
    }

    public synchronized void publish(WritingSnapshot next) throws IOException {
        if (next == null) throw new IllegalArgumentException("快照不能为空");
        store.save(next);
        current = next;
    }
}
