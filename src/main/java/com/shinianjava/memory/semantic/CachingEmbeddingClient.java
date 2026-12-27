package com.shinianjava.memory.semantic;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** 给 {@link EmbeddingClient} 增加按文本缓存，避免对同一文本重复调用 embedding（降成本与延迟）。 */
public final class CachingEmbeddingClient implements EmbeddingClient {
    private final EmbeddingClient delegate;
    private final Map<String, double[]> cache = new ConcurrentHashMap<>();

    public CachingEmbeddingClient(EmbeddingClient delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    @Override
    public double[] embed(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("待向量化文本为空");
        double[] cached = cache.get(text);
        if (cached != null) return cached.clone();
        double[] vector = delegate.embed(text);
        cache.put(text, vector.clone());
        return vector.clone();
    }

    public int size() {
        return cache.size();
    }
}
