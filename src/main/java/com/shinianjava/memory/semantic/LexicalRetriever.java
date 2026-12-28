package com.shinianjava.memory.semantic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 关键词（词法）检索：用中文/字母 bigram 的重合度打分，补向量检索对"专有名词/人名/术语"的漏召回。
 * 纯代码、无外部模型，适合与向量召回做混合（RRF）。
 */
public final class LexicalRetriever {
    public record Scored(String id, double score) {}

    public List<Scored> rank(String query, List<SemanticRecallRanker.Fragment> fragments) {
        if (query == null || query.isBlank() || fragments == null || fragments.isEmpty()) return List.of();
        Set<String> queryGrams = new HashSet<>(bigrams(query));
        if (queryGrams.isEmpty()) return List.of();
        var scored = new ArrayList<Scored>(fragments.size());
        for (var fragment : fragments) {
            Set<String> textGrams = new HashSet<>(bigrams(fragment.text()));
            int hit = 0;
            for (String gram : queryGrams) if (textGrams.contains(gram)) hit++;
            double score = (double) hit / queryGrams.size();
            if (score > 0) scored.add(new Scored(fragment.id(), score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed().thenComparing(Scored::id));
        return List.copyOf(scored);
    }

    /** 去标点空白后取字符 bigram（单字符退化为 unigram）。 */
    static List<String> bigrams(String text) {
        String s = text == null ? "" : text.replaceAll("[^\\p{IsHan}\\p{Alnum}]", "");
        var out = new ArrayList<String>();
        if (s.isEmpty()) return out;
        if (s.length() == 1) {
            out.add(s);
            return out;
        }
        for (int i = 0; i + 1 < s.length(); i++) out.add(s.substring(i, i + 2));
        return out;
    }
}
