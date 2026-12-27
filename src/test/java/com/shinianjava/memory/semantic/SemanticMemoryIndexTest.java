package com.shinianjava.memory.semantic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticMemoryIndexTest {

    @Test
    void ranksMoreRelatedChunksFirstAndRespectsK() {
        var index = new SemanticMemoryIndex(new HashingEmbeddingClient(128));
        index.put("a", "剑客 拔剑 决斗");
        index.put("b", "公主 花园 玫瑰");
        index.put("c", "剑客 决斗 报仇");
        var hits = index.search("剑客 决斗", 2);
        assertEquals(2, hits.size());
        assertTrue(hits.stream().noneMatch(hit -> hit.id().equals("b")), "不相关块不应进入 top-2");
    }

    @Test
    void cosineRejectsDimensionMismatch() {
        assertThrows(IllegalArgumentException.class,
                () -> SemanticMemoryIndex.cosine(new double[] {1}, new double[] {1, 2}));
    }

    @Test
    void blankQueryReturnsEmpty() {
        var index = new SemanticMemoryIndex(new HashingEmbeddingClient(16));
        index.put("a", "x");
        assertTrue(index.search("  ", 3).isEmpty());
    }

    @Test
    void putRejectsBlankText() {
        var index = new SemanticMemoryIndex(new HashingEmbeddingClient(16));
        assertThrows(IllegalArgumentException.class, () -> index.put("a", "  "));
    }

    @Test
    void sizeCountsIndexedChunks() {
        var index = new SemanticMemoryIndex(new HashingEmbeddingClient(16));
        index.put("a", "一");
        index.put("b", "二");
        assertEquals(2, index.size());
    }
}
