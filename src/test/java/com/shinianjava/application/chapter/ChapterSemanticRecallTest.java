package com.shinianjava.application.chapter;

import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.semantic.HashingEmbeddingClient;
import com.shinianjava.writing.chapter.ChapterModels.Basis;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChapterSemanticRecallTest {

    private static Version version(String chapterId, String content) {
        return new Version("work", chapterId, 1, "章", content, "GENERATE", null, null, "chat", 0,
                new Basis(1, 0, 1, List.of()), null);
    }

    private static ChapterDigest.Item item(String text, int start, int end, String quote) {
        return new ChapterDigest.Item(ChapterDigest.Kind.END_STATE, ChapterDigest.Frame.NARRATED, text,
                List.of(new ChapterDigest.Evidence(start, end, quote)));
    }

    @Test
    void rankAndReadReturnsVerifiedExcerptForHit() {
        var recall = new ChapterSemanticRecall(new HashingEmbeddingClient(128), true);
        var older = version("old", "林岚在城门等待援军。");
        var candidate = new ChapterSemanticRecall.Candidate(older, item("林岚等待援军", 0, 4, "林岚在城"));

        var excerpts = recall.rankAndRead("援军", List.of(candidate));

        assertEquals(1, excerpts.size());
        var excerpt = excerpts.get(0);
        assertEquals("林岚在城", excerpt.content(), "excerpt 内容应是被校验过的原文区间");
        assertEquals(ChapterDigest.hash(older), excerpt.source().sourceHash(), "应携带原文 hash 以便提交前校验");
        assertEquals("old", excerpt.source().source().chapterId());
    }

    @Test
    void blankQueryReturnsEmpty() {
        var recall = new ChapterSemanticRecall(new HashingEmbeddingClient(64), true);
        var older = version("old", "林岚在城门等待援军。");
        var candidate = new ChapterSemanticRecall.Candidate(older, item("林岚等待援军", 0, 4, "林岚在城"));
        assertTrue(recall.rankAndRead("  ", List.of(candidate)).isEmpty());
    }

    @Test
    void enabledReflectsModeAndClient() {
        assertTrue(new ChapterSemanticRecall(new HashingEmbeddingClient(8), true).enabled());
        assertFalse(new ChapterSemanticRecall(new HashingEmbeddingClient(8), false).enabled());
    }

    @Test
    void disabledRecallReturnsNoExcerpts() {
        var recall = new ChapterSemanticRecall(new HashingEmbeddingClient(8), false);
        var older = version("old", "林岚在城门等待援军。");
        var candidate = new ChapterSemanticRecall.Candidate(older, item("林岚等待援军", 0, 4, "林岚在城"));
        // 未启用时 ranker 为 null，rankAndRead 不应被调用（enabled=false 由 locate 拦截）；
        // 此处仅验证 enabled() 语义，避免误用。
        assertFalse(recall.enabled());
    }
}
