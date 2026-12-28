package com.shinianjava.memory.semantic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Bm25RetrieverTest {

    private static SemanticRecallRanker.Fragment f(String id, String text) {
        return new SemanticRecallRanker.Fragment(id, text, id);
    }

    @Test
    void rareProperNounBoostsItsDocument() {
        var fragments = List.of(
                f("tax", "每章都出现的普通叙述与对白内容"),
                f("chenjiu", "走私集团头目陈九察觉内鬼"),
                f("others", "另外一段与案件无关的普通内容"));
        var bm25 = new Bm25Retriever(fragments);
        var ranked = bm25.rank("陈九");
        assertEquals("chenjiu", ranked.get(0).id(), "稀有专名应把对应片段排第一");
    }

    @Test
    void blankQueryReturnsEmpty() {
        var bm25 = new Bm25Retriever(List.of(f("a", "内容")));
        assertTrue(bm25.rank("  ").isEmpty());
    }
}
