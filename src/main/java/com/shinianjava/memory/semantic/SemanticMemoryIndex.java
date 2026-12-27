package com.shinianjava.memory.semantic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 内存向量索引：文本块 → 向量 → 余弦相似度 top-K。用于章节记忆的语义召回（RAG 检索层）。 */
public final class SemanticMemoryIndex {
    public record Hit(String id, double score) {}

    private final EmbeddingClient client;
    private final Map<String, double[]> vectors = new LinkedHashMap<>();
    private final Map<String, String> texts = new LinkedHashMap<>();

    public SemanticMemoryIndex(EmbeddingClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    public void put(String id, String text) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("id 不能为空");
        if (text == null || text.isBlank()) throw new IllegalArgumentException("文本不能为空");
        double[] vector = client.embed(text);
        if (vector == null || vector.length == 0) throw new IllegalArgumentException("向量为空");
        vectors.put(id, vector);
        texts.put(id, text);
    }

    public int size() {
        return vectors.size();
    }

    public String text(String id) {
        return texts.get(id);
    }

    public List<Hit> search(String query, int k) {
        if (query == null || query.isBlank() || k <= 0) return List.of();
        double[] q = client.embed(query);
        var hits = new ArrayList<Hit>(vectors.size());
        for (var entry : vectors.entrySet()) {
            hits.add(new Hit(entry.getKey(), cosine(q, entry.getValue())));
        }
        hits.sort((a, b) -> Double.compare(b.score(), a.score()));
        return hits.size() > k ? List.copyOf(hits.subList(0, k)) : List.copyOf(hits);
    }

    static double cosine(double[] a, double[] b) {
        if (a.length != b.length) throw new IllegalArgumentException("向量维度不一致");
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na == 0 || nb == 0) return 0;
        return dot / Math.sqrt(na * nb);
    }
}
