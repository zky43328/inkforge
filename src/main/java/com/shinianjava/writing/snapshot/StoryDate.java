package com.shinianjava.writing.snapshot;

import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.story.StoryVersion;

import java.util.List;
import java.util.Map;

// 捆绑story和版本列表
public record StoryDate(Map<String,Story> stories, Map<String, List<StoryVersion>> versions) {
}
