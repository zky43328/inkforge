package com.shinianjava.writing.candidate;

public record CreateCandidateRequest (String title,String content) {
    // 作品ID放在URL中,标题和正文放在请求体中
}
