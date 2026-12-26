package com.shinianjava.writing.candidate;

public record StoryCandidate(
        String id, // 候选自己的编号
        String storyId, // 候选属于哪篇作品
        int baseVersion, // 基于作品的第几版生成,防止旧候选覆盖新稿
        String title, // 建议采用的标题
        String content, // 建议采用的正文
        CandidateStatus status // 当前审阅状态
         ) {
}
