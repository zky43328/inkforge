package com.shinianjava.agent.tool.cases;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.agent.knowledge.StoryCaseLibrary;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;

/** Read-only reference retrieval. The model can choose search terms, but cannot supply file paths. */
public final class SearchStoryCasesTool implements ToolExecutor {
    public static final String NAME = "search_story_cases";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final StoryCaseLibrary library;
    public SearchStoryCasesTool(StoryCaseLibrary library) { this.library = library; }

    @Override public ToolDefinition definition() {
        return new ToolDefinition(NAME,
                "搜索作者提供的本地短篇参考案例。用1至6个与创作问题相关的具体关键词，可指定系列；返回最多3篇案例的短片段、来源和字符位置。用于理解写作技巧，提炼方法并提出原创建议。",
                """
                {"type":"object","properties":{"keywords":{"type":"array","items":{"type":"string","minLength":1,"maxLength":32},"minItems":1,"maxItems":6},"series":{"type":"string","maxLength":100}},"required":["keywords"],"additionalProperties":false}
                """);
    }

    @Override public Result execute(String arguments) {
        try {
            if (arguments == null || arguments.getBytes(StandardCharsets.UTF_8).length > 4096) return invalid();
            var root = JSON.readTree(arguments);
            if (root == null || !root.isObject() || !Set.of("keywords", "series").containsAll(root.propertyNames())) return invalid();
            var items = root.path("keywords");
            if (!items.isArray() || items.isEmpty() || items.size() > 6) return invalid();
            var keywords = new ArrayList<String>();
            for (var item : items) {
                if (!item.isTextual() || item.asString().isBlank() || item.asString().length() > 32
                        || item.asString().chars().anyMatch(Character::isISOControl)) return invalid();
                keywords.add(item.asString());
            }
            String series = null;
            if (root.has("series")) {
                var value = root.get("series");
                if (!value.isTextual() || value.asString().isBlank() || value.asString().length() > 100) return invalid();
                series = value.asString();
            }
            var hits = library.search(keywords, series);
            String status = hits.isEmpty() ? "NOT_FOUND" : "OK";
            var result = JSON.createObjectNode().put("status", status).put("corpusVersion", library.version())
                    .put("sourceType", "author_reference_story").put("positionUnit", "unicode_code_point_zero_based_end_exclusive");
            result.set("availableSeries", JSON.valueToTree(library.sources().stream().map(StoryCaseLibrary.Source::series).distinct().toList()));
            result.set("hits", JSON.valueToTree(hits));
            return new Result(status, JSON.writeValueAsString(result));
        } catch (JacksonException e) { return invalid(); }
    }

    private Result invalid() {
        return new Result("INVALID_TOOL_ARGUMENTS", "{\"status\":\"INVALID_TOOL_ARGUMENTS\",\"message\":\"请提供有效关键词和可选系列\"}");
    }
}
