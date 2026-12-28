package com.shinianjava.memory.semantic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RrfFusionTest {

    @Test
    void fusesByRankNotScore() {
        var rrf = new RrfFusion(60);
        // a: 1/61+1/62, b: 1/62+1/61 (相同), c: 1/63 (更低) -> a、b 并列前列，c 最后
        var fused = rrf.fuse(List.of(List.of("a", "b", "c"), List.of("b", "a")));
        assertEquals(List.of("a", "b", "c"), fused);
    }

    @Test
    void ignoresNullRankingsAndDedups() {
        var rrf = new RrfFusion();
        var fused = rrf.fuse(java.util.Arrays.asList(List.of("x", "y"), null, List.of("y")));
        assertTrue(fused.contains("x"));
        assertEquals(2, fused.size());
    }
}
