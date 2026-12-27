package com.shinianjava.memory.semantic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticRecallRankerTest {

    private final SemanticRecallRanker ranker = new SemanticRecallRanker(new HashingEmbeddingClient(128));

    private static SemanticRecallRanker.Fragment f(String id, String text) {
        return new SemanticRecallRanker.Fragment(id, text, id);
    }

    @Test
    void ranksMoreRelatedFragmentsFirstAndRespectsTopK() {
        var fragments = List.of(
                f("a", "剑客 拔剑 决斗"),
                f("b", "公主 花园 玫瑰"),
                f("c", "剑客 决斗 报仇"));
        var ranked = ranker.rank("剑客 决斗", fragments, 2);
        assertEquals(2, ranked.size());
        assertTrue(ranked.stream().noneMatch(s -> s.fragment().id().equals("b")),
                "不相关片段不应进入 top-2");
    }

    @Test
    void clampsToFragmentCountWhenTopKTooLarge() {
        var fragments = List.of(f("a", "一"), f("b", "二"));
        assertEquals(2, ranker.rank("一", fragments, 10).size());
    }

    @Test
    void blankQueryOrEmptyFragmentsReturnsEmpty() {
        assertTrue(ranker.rank("  ", List.of(f("a", "x")), 3).isEmpty());
        assertTrue(ranker.rank("x", List.of(), 3).isEmpty());
    }

    @Test
    void payloadIsPreserved() {
        var ranked = ranker.rank("剑客", List.of(f("a", "剑客 决斗")), 1);
        assertEquals("a", ranked.get(0).fragment().payload());
    }
}
