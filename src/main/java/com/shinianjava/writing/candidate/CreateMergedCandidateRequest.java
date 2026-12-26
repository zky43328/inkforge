package com.shinianjava.writing.candidate;

public record CreateMergedCandidateRequest(
        int expectedVersion, // 作者本次审阅,合并时看到的当前稿版本
        String title, // 作者合并后的标题
        String content // 作者合并后的正文
) {
}
