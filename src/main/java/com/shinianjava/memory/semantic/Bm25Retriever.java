package com.shinianjava.memory.semantic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * BM25 关键词检索（term = 字符 bigram）：TF 饱和 + IDF（越稀有的词权重越高）+ 文档长度归一化。
 * 相比简单"共享块数"，IDF 让专名/术语/编号这类稀有词成为强线索，补向量对专名的短板。
 */
public final class Bm25Retriever {
    public record Scored(String id, double score) {}

    private final double k1 = 1.5;
    private final double b = 0.75;
    private final List<String> ids = new ArrayList<>();
    private final List<Map<String, Integer>> termFreqs = new ArrayList<>();
    private final int[] lengths;
    private final Map<String, Integer> docFreq = new HashMap<>();
    private final double avgLength;
    private final int size;

    public Bm25Retriever(List<SemanticRecallRanker.Fragment> fragments) {
        this.size = fragments.size();
        this.lengths = new int[size];
        int total = 0;
        for (int i = 0; i < size; i++) {
            var fragment = fragments.get(i);
            ids.add(fragment.id());
            var grams = LexicalRetriever.bigrams(fragment.text());
            var tf = new HashMap<String, Integer>();
            for (String gram : grams) tf.merge(gram, 1, Integer::sum);
            termFreqs.add(tf);
            lengths[i] = grams.size();
            total += grams.size();
            for (String gram : tf.keySet()) docFreq.merge(gram, 1, Integer::sum);
        }
        this.avgLength = size == 0 ? 0 : (double) total / size;
    }

    public List<Scored> rank(String query) {
        if (query == null || query.isBlank() || size == 0) return List.of();
        var queryGrams = LexicalRetriever.bigrams(query);
        var scored = new ArrayList<Scored>();
        for (int i = 0; i < size; i++) {
            double score = 0;
            var tf = termFreqs.get(i);
            for (String gram : queryGrams) {
                Integer freq = tf.get(gram);
                if (freq == null) continue;
                int df = docFreq.getOrDefault(gram, 0);
                double idf = Math.log(1 + (size - df + 0.5) / (df + 0.5));
                double denom = freq + k1 * (1 - b + b * lengths[i] / avgLength);
                score += idf * (freq * (k1 + 1)) / denom;
            }
            if (score > 0) scored.add(new Scored(ids.get(i), score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed().thenComparing(Scored::id));
        return List.copyOf(scored);
    }
}
