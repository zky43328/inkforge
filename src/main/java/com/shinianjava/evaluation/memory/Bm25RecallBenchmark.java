package com.shinianjava.evaluation.memory;

import com.shinianjava.memory.semantic.Bm25Retriever;
import com.shinianjava.memory.semantic.CachingEmbeddingClient;
import com.shinianjava.memory.semantic.DashScopeEmbeddingClient;
import com.shinianjava.memory.semantic.RrfFusion;
import com.shinianjava.memory.semantic.SemanticRecallRanker;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 对比评测（升级版关键词）：纯向量 / 纯 BM25 / 混合(向量+BM25, RRF) 的 Recall@K / MRR。 */
public final class Bm25RecallBenchmark {
    private Bm25RecallBenchmark() {}

    record Metrics(double recall1, double recall3, double recallK, double mrr) {}

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = parse(args);
        var data = MemoryRecallDataset.read(Files.readString(Path.of(require(opts, "dataset"))));
        int k = Integer.parseInt(opts.getOrDefault("k", "5"));
        long timeout = Long.parseLong(opts.getOrDefault("timeout-ms", "20000"));
        String model = opts.getOrDefault("model", DashScopeEmbeddingClient.DEFAULT_MODEL);
        String keyEnv = opts.getOrDefault("key-env", "DASHSCOPE_API_KEY");

        var client = new CachingEmbeddingClient(
                new DashScopeEmbeddingClient(model, timeout, () -> System.getenv(keyEnv)));
        var fragments = new ArrayList<SemanticRecallRanker.Fragment>();
        for (var chunk : data.chunks()) {
            fragments.add(new SemanticRecallRanker.Fragment(chunk.id(), chunk.text(), chunk.id()));
        }
        var vector = new SemanticRecallRanker(client);
        var bm25 = new Bm25Retriever(fragments);
        var rrf = new RrfFusion();
        int n = data.chunks().size();

        Metrics vectorM = evaluate(data, k,
                q -> vector.rank(q.text(), fragments, n).stream().map(s -> s.fragment().id()).toList());
        Metrics bm25M = evaluate(data, k,
                q -> bm25.rank(q.text()).stream().map(Bm25Retriever.Scored::id).toList());
        Metrics hybridM = evaluate(data, k, q -> {
            var v = vector.rank(q.text(), fragments, n).stream().map(s -> s.fragment().id()).toList();
            var l = bm25.rank(q.text()).stream().map(Bm25Retriever.Scored::id).toList();
            var fused = rrf.fuse(List.of(v, l));
            return fused.size() > k ? fused.subList(0, k) : fused;
        });

        System.out.println("cases=" + data.queries().size() + " chunks=" + n + " k=" + k);
        printRow("PURE_VECTOR", vectorM, k);
        printRow("PURE_BM25", bm25M, k);
        printRow("HYBRID_V+BM25", hybridM, k);

        String out = opts.get("output");
        if (out != null) {
            Path dir = Path.of(out).toAbsolutePath().normalize();
            Files.createDirectories(dir);
            String report = "{\"cases\":" + data.queries().size() + ",\"chunks\":" + n + ",\"k\":" + k
                    + ",\"pure_vector\":" + json(vectorM, k)
                    + ",\"pure_bm25\":" + json(bm25M, k)
                    + ",\"hybrid_vector_bm25\":" + json(hybridM, k) + "}";
            Files.writeString(dir.resolve("report.json"), report);
            System.out.println("report=" + dir.resolve("report.json"));
        }
    }

    static Metrics evaluate(MemoryRecallDataset data, int k,
                            Function<MemoryRecallDataset.Query, List<String>> ranker) {
        int total = data.queries().size();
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
        return new Metrics((double) r1 / total, (double) r3 / total, (double) rk / total, mrr / total);
    }

    static void printRow(String name, Metrics m, int k) {
        System.out.printf("%-13s recall@1=%5.1f%%  recall@3=%5.1f%%  recall@%d=%5.1f%%  MRR=%.3f%n",
                name, m.recall1() * 100, m.recall3() * 100, k, m.recallK() * 100, m.mrr());
    }

    static String json(Metrics m, int k) {
        return "{\"recall@1\":" + m.recall1() + ",\"recall@3\":" + m.recall3()
                + ",\"recall@" + k + "\":" + m.recallK() + ",\"mrr\":" + m.mrr() + "}";
    }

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
