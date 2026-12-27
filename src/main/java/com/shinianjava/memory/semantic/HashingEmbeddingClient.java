package com.shinianjava.memory.semantic;

/**
 * 确定性、非语义的字符哈希向量，仅供离线单测与管线验证。
 * 它不代表真实语义，不能用于产出 RAG 质量指标（真实指标须用 {@link DashScopeEmbeddingClient}）。
 */
public final class HashingEmbeddingClient implements EmbeddingClient {
    private final int dimensions;

    public HashingEmbeddingClient(int dimensions) {
        if (dimensions <= 0) throw new IllegalArgumentException("维度必须为正");
        this.dimensions = dimensions;
    }

    @Override
    public double[] embed(String text) {
        double[] vector = new double[dimensions];
        if (text == null) return vector;
        for (int i = 0; i < text.length(); i++) {
            int cp = text.codePointAt(i);
            vector[Math.floorMod(cp * 31 + i, dimensions)] += 1.0;
        }
        return normalize(vector);
    }

    static double[] normalize(double[] vector) {
        double norm = 0;
        for (double x : vector) norm += x * x;
        norm = Math.sqrt(norm);
        if (norm > 0) for (int i = 0; i < vector.length; i++) vector[i] /= norm;
        return vector;
    }
}
