package com.shinianjava.evaluation.memory;

import com.shinianjava.memory.semantic.DashScopeEmbeddingClient;
import com.shinianjava.memory.semantic.SemanticMemoryIndex;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 章节记忆语义召回评测：对比「向量检索」与「字面匹配」的 Recall@K / MRR。
 * 自建小语料，指标仅代表该语料上的检索命中率，不是生成质量或线上统计。
 */
public final class MemoryRecallBenchmark {
    private MemoryRecallBenchmark() {}

    record Metrics(double recall1, double recall3, double recallK, double mrr) {}

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = parse(args);
        String dataset = Files.readString(Path.of(require(opts, "dataset")));
        int k = Integer.parseInt(opts.getOrDefault("k", "5"));
        long timeout = Long.parseLong(opts.getOrDefault("timeout-ms", "20000"));
        String model = opts.getOrDefault("model", DashScopeEmbeddingClient.DEFAULT_MODEL);
        String keyEnv = opts.getOrDefault("key-env", "DASHSCOPE_API_KEY");
        var data = MemoryRecallDataset.read(dataset);

        var client = new DashScopeEmbeddingClient(model, timeout, () -> System.getenv(keyEnv));
        var index = new SemanticMemoryIndex(client);
        for (var chunk : data.chunks()) index.put(chunk.id(), chunk.text());

        Metrics vector = evaluate(data, q -> index.search(q.text(), data.chunks().size()).stream()
                .map(SemanticMemoryIndex.Hit::id).toList(), k);
        Metrics lexical = evaluate(data, q -> lexicalRanking(data.chunks(), q), k);

        System.out.println("cases=" + data.queries().size() + " chunks=" + data.chunks().size() + " k=" + k);
        System.out.println("VECTOR  recall@1=" + pct(vector.recall1) + " recall@3=" + pct(vector.recall3)
                + " recall@" + k + "=" + pct(vector.recallK) + " MRR=" + fmt(vector.mrr));
        System.out.println("LEXICAL recall@1=" + pct(lexical.recall1) + " recall@3=" + pct(lexical.recall3)
                + " recall@" + k + "=" + pct(lexical.recallK) + " MRR=" + fmt(lexical.mrr));

        String out = opts.get("output");
        if (out != null) {
            Path dir = Path.of(out).toAbsolutePath().normalize();
            Files.createDirectories(dir);
            String report = "{\"cases\":" + data.queries().size() + ",\"chunks\":" + data.chunks().size()
                    + ",\"k\":" + k
                    + ",\"vector\":{\"recall@1\":" + vector.recall1 + ",\"recall@3\":" + vector.recall3
                    + ",\"recall@K\":" + vector.recallK + ",\"mrr\":" + vector.mrr + "}"
                    + ",\"lexical\":{\"recall@1\":" + lexical.recall1 + ",\"recall@3\":" + lexical.recall3
                    + ",\"recall@K\":" + lexical.recallK + ",\"mrr\":" + lexical.mrr + "}}";
            Files.writeString(dir.resolve("report.json"), report);
            System.out.println("report=" + dir.resolve("report.json"));
        }
    }

    static Metrics evaluate(MemoryRecallDataset data, Function<MemoryRecallDataset.Query, List<String>> ranker, int k) {
        int n = data.queries().size();
        int r1 = 0, r3 = 0, rk = 0;
        double mrr = 0;
        for (var q : data.queries()) {
            List<String> ranked = ranker.apply(q);
            int rank = -1;
            for (int i = 0; i < ranked.size(); i++) {
                if (q.expected().contains(ranked.get(i))) { rank = i + 1; break; }
            }
            if (rank == 1) r1++;
            if (rank >= 1 && rank <= 3) r3++;
            if (rank >= 1 && rank <= k) rk++;
            if (rank >= 1) mrr += 1.0 / rank;
        }
        return new Metrics((double) r1 / n, (double) r3 / n, (double) rk / n, mrr / n);
    }

    static List<String> lexicalRanking(List<MemoryRecallDataset.Chunk> chunks, MemoryRecallDataset.Query q) {
        record Scored(String id, int score) {}
        var list = new ArrayList<Scored>();
        for (var chunk : chunks) list.add(new Scored(chunk.id(), overlap(q.text(), chunk.text())));
        list.sort((a, b) -> Integer.compare(b.score(), a.score()));
        return list.stream().map(Scored::id).toList();
    }

    /** 字面匹配基线：query 中去重后的字符有多少出现在 chunk 文本中。 */
    static int overlap(String query, String text) {
        int count = 0;
        var seen = new HashSet<Integer>();
        for (int i = 0; i < query.length(); i++) {
            int cp = query.codePointAt(i);
            if (!seen.add(cp)) continue;
            if (text.indexOf(cp) >= 0) count++;
        }
        return count;
    }

    static String pct(double x) { return String.format("%.1f%%", x * 100); }

    static String fmt(double x) { return String.format("%.3f", x); }

    static Map<String, String> parse(String[] args) {
        var map = new HashMap<String, String>();
        if (args.length % 2 != 0) throw new IllegalArgumentException("参数必须为 --name value");
        for (int i = 0; i < args.length; i += 2) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("参数必须以 -- 开头");
            map.put(args[i].substring(2), args[i + 1]);
        }
        return map;
    }

    static String require(Map<String, String> opts, String key) {
        String value = opts.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少参数 " + key);
        return value;
    }
}
