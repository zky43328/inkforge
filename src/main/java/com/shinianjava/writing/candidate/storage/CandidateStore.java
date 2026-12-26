package com.shinianjava.writing.candidate.storage;


import com.shinianjava.writing.candidate.StoryCandidate;

import java.io.IOException;
import java.util.Map;

// 为候选定义存储接口
public interface CandidateStore {

    // 候选ID+候选对象
    Map<String, StoryCandidate> load() throws IOException; // 读取候选数据

    // 保存整份候选数据
    void save(Map<String, StoryCandidate> candidates) throws IOException;
}
