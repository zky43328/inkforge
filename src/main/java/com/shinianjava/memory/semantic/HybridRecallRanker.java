package com.shinianjava.memory.semantic;

import java.util.List;
import java.util.Objects;

/**
 * 混合召回：向量语义召回 + 关键词词法召回，两路取前 perRoute，再用 RRF 融合成最终 top-K。
 * 独立、可离线测（假 embedding 即可），不依赖业务结构。
 */
public final class HybridRecallRanker {
    private final SemanticRecallRanker vector;
    private final LexicalRetriever lexical = new LexicalRetriever();
    private final RrfFusion rrf;
    private final int perRoute;

    public HybridRecallRanker(EmbeddingClient client) {
        this(client, 20, new RrfFusion());
    }

    public HybridRecallRanker(EmbeddingClient client, int perRoute, RrfFusion rrf) {
        this.vector = new SemanticRecallRanker(Objects.requireNonNull(client));
        this.perRoute = perRoute > 0 ? perRoute : 20;
        this.rrf = Objects.requireNonNull(rrf);
    }

    public List<String> rank(String query, List<SemanticRecallRanker.Fragment> fragments, int topK) {
        if (query == null || query.isBlank() || fragments == null || fragments.isEmpty() || topK <= 0) {
            return List.of();
        }
        int route = Math.min(perRoute, fragments.size());
        var vectorRank = vector.rank(query, fragments, route).stream()
                .map(scored -> scored.fragment().id()).toList();
        var lexicalRank = lexical.rank(query, fragments).stream()
                .map(LexicalRetriever.Scored::id).toList();
        var fused = rrf.fuse(List.of(vectorRank, lexicalRank));
        return fused.size() > topK ? List.copyOf(fused.subList(0, topK)) : List.copyOf(fused);
    }
}
