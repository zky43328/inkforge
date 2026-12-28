package com.shinianjava.memory.semantic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RRF（Reciprocal Rank Fusion，倒数名次融合）：把多路召回结果"按名次"融合成一个排序。
 * score(d) = Σ 1/(k + rank_i(d))。用名次而非分数，避免"向量余弦"与"关键词分数"量纲不可比。
 */
public final class RrfFusion {
    private final int k;

    public RrfFusion() {
        this(60);
    }

    public RrfFusion(int k) {
        if (k <= 0) throw new IllegalArgumentException("k 必须为正");
        this.k = k;
    }

    public List<String> fuse(List<List<String>> rankings) {
        var scores = new LinkedHashMap<String, Double>();
        for (List<String> ranking : rankings) {
            if (ranking == null) continue;
            for (int i = 0; i < ranking.size(); i++) {
                String id = ranking.get(i);
                if (id == null) continue;
                scores.merge(id, 1.0 / (k + (i + 1)), Double::sum);
            }
        }
        var entries = new ArrayList<>(scores.entrySet());
        entries.sort((a, b) -> {
            int byScore = Double.compare(b.getValue(), a.getValue());
            return byScore != 0 ? byScore : a.getKey().compareTo(b.getKey());
        });
        var fused = new ArrayList<String>(entries.size());
        for (var entry : entries) fused.add(entry.getKey());
        return List.copyOf(fused);
    }
}
