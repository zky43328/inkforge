package com.shinianjava.writing.candidate;

import com.shinianjava.writing.story.StoryVersion;

public record CandidateReview(
        StoryCandidate candidate,
        StoryVersion base,
        StoryVersion current,
        boolean outdated
        ) {
}
