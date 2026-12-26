package com.shinianjava.writing.outline.storage;

import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.platform.PlatformSelection;

import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;

/**
 * 大纲与平台选择的仓储契约。让 {@code WritingSnapshotService} 只依赖本接口，
 * 由 Spring 按 profile 注入快照实现（文件模式）或 MySQL 实现，去掉 {@code if(database!=null)} 双写。
 */
public interface OutlineRepository {

    List<OutlineVersion> history(String workId);

    OutlineVersion accepted(String workId);

    OutlineVersion pending(String workId);

    void requireUnchanged(String workId, List<OutlineVersion> expectedHistory);

    <T> T guard(String workId, List<OutlineVersion> expectedHistory, Supplier<T> commit);

    OutlineVersion create(String workId, String content, int sourceMessageIndex) throws IOException;

    OutlineVersion createIfUnchanged(String workId, List<OutlineVersion> expectedHistory,
                                     String content, int sourceMessageIndex) throws IOException;

    OutlineVersion accept(String workId, int version) throws IOException;

    OutlineVersion acceptIfUnchanged(String workId, List<OutlineVersion> expectedHistory, int version) throws IOException;

    List<PlatformSelection> selections(String workId);

    PlatformSelection selection(String workId);

    PlatformSelection selectIfUnchanged(String workId, List<OutlineVersion> expectedHistory,
                                        long expectedRevision, PlatformSelection proposed) throws IOException;
}
