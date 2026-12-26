package com.shinianjava.writing.snapshot;


import java.io.IOException;

// Isolated learning experiment; not wired into the existing services.
public interface WritingSnapshotStore {
    WritingSnapshot load() throws IOException;

    void save(WritingSnapshot snapshot) throws IOException;
}
