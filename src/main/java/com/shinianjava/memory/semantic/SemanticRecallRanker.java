package com.shinianjava.memory.semantic;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 语义召回核心：给定候选片段与查询文本，用 embedding 余弦相似度返回 top-K 片段。
 * 不依赖业务结构（片段用 payload 挂载原始信息），便于单测与后续接入续写召回。
 */
public final class SemanticRecallRanker {
    public record Fragment(String id, String text, Object payload) {}

    public record Scored(Fragment fragment, double score) {}

    private final EmbeddingClient client;

    public SemanticRecallRanker(EmbeddingClient client) {
        this.client = Objects.requireNonNull(client);
    }

    public List<Scored> rank(String query, List<Fragment> fragments, int topK) {
        if (query == null || query.isBlank() || topK <= 0 || fragments == null || fragments.isEmpty()) {
            return List.of();
        }
        double[] queryVector = client.embed(query);
        var scored = new ArrayList<Scored>(fragments.size());
        for (Fragment fragment : fragments) {
            double[] vector = client.embed(fragment.text());
            scored.add(new Scored(fragment, SemanticMemoryIndex.cosine(queryVector, vector)));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));
        return scored.size() > topK ? List.copyOf(scored.subList(0, topK)) : List.copyOf(scored);
    }
}
