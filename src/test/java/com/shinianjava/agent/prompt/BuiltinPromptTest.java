package com.shinianjava.agent.prompt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class BuiltinPromptTest {
    @Test void startupRejectsMissingEmptyMalformedAndUnresolvedResources() throws Exception {
        assertThrows(IllegalStateException.class, () -> BuiltinPrompt.read(null, "missing.md"));
        assertThrows(IllegalStateException.class, () -> BuiltinPrompt.read(bytes("\n"), "empty.md"));
        assertThrows(java.io.IOException.class, () -> BuiltinPrompt.read(
                new ByteArrayInputStream(new byte[]{(byte) 0xff}), "malformed.md"));
        assertThrows(IllegalStateException.class, () -> BuiltinPrompt.read(bytes("prompt"), "invalid.md", "PLACEHOLDER"));
        assertEquals("prompt PLACEHOLDER\n", BuiltinPrompt.read(bytes("prompt PLACEHOLDER\n"), "valid.md", "PLACEHOLDER"));
    }

    @Test void chapterNoteQuestionStopsAfterSufficientAdoptedSource() {
        String prompt = BuiltinPrompt.STUDIO_DISCUSSION.text();
        assertTrue(prompt.contains("已有定位时不要额外查章节目录"));
        assertTrue(prompt.contains("采用版原文已经能回答时，直接作答"));
        assertTrue(prompt.contains("只在笔记缺失且无法直接定位原文"));
    }

    @Test void chapterRecallGuidanceAllowsSuspenseAndNewRevelations() {
        String prompt = BuiltinPrompt.CHAPTER_GENERATE.text();
        assertTrue(prompt.contains("来源和证据程度可以留到后文"));
        assertTrue(prompt.contains("新事件、偶遇或发现可以自然揭开旧谜团"));
        assertTrue(prompt.contains("作者明确要求沿用某项既有事实"));
    }

    private ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
