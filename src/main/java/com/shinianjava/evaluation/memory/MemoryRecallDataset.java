package com.shinianjava.evaluation.memory;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/** 章节记忆语义召回评测集（自建小语料；诚实标注，非生产统计）。 */
public record MemoryRecallDataset(List<Chunk> chunks, List<Query> queries) {
    public record Chunk(String id, String text) {}

    public record Query(String id, String text, List<String> expected) {}

    public static MemoryRecallDataset read(String json) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("数据集为空");
        var mapper = JsonMapper.builder().build();
        var data = mapper.readValue(json, MemoryRecallDataset.class);
        if (data == null || data.chunks() == null || data.chunks().isEmpty()
                || data.queries() == null || data.queries().isEmpty()) {
            throw new IllegalArgumentException("数据集缺少 chunks / queries");
        }
        return data;
    }
}
