package com.shinianjava.memory.semantic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridRecallRankerTest {

    private static SemanticRecallRanker.Fragment f(String id, String text) {
        return new SemanticRecallRanker.Fragment(id, text, id);
    }

    @Test
    void hybridTopKIncludesLexicallyMatchedFragmentAndExcludesIrrelevant() {
        var fragments = List.of(
                f("a", "林墨侦探来到港口灯塔"),
                f("b", "花园里的玫瑰与公主"),
                f("c", "灯塔下的真相与陈九"));
        var ranker = new HybridRecallRanker(new HashingEmbeddingClient(128));
        var top = ranker.rank("灯塔 林墨", fragments, 2);
        assertTrue(top.contains("a"), "含关键词/语义的片段应进入 top-2");
        assertFalse(top.contains("b"), "无关片段不应进入 top-2");
    }

    @Test
    void blankInputsReturnEmpty() {
        var ranker = new HybridRecallRanker(new HashingEmbeddingClient(16));
        assertTrue(ranker.rank("  ", List.of(f("a", "x")), 3).isEmpty());
        assertTrue(ranker.rank("x", List.of(), 3).isEmpty());
    }
}
