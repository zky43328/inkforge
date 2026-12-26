package com.shinianjava.writing.story.storage;

import com.shinianjava.writing.snapshot.StoryDate;

import java.io.IOException;

public interface StoryStore {

    // 返回作品与版本数据
    StoryDate load() throws IOException;

    // 保存整份数据,失败时抛出异常
    void save(StoryDate data) throws IOException;
}
