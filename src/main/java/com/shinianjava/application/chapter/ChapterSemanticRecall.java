package com.shinianjava.application.chapter;

import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.semantic.CachingEmbeddingClient;
import com.shinianjava.memory.semantic.EmbeddingClient;
import com.shinianjava.memory.semantic.SemanticRecallRanker;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.ChapterSourceRange;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * 章节续写的语义召回（RAG）通道：把"前一章之前各章的 digest 条目"做向量语义检索，
 * 命中后回原文截取已采用正文片段（复用 SourceRange + hash 校验）。默认关闭（chapter.recall.mode=lexical）。
 */
@Component
public final class ChapterSemanticRecall {
    static final int MAX_EXCERPTS = 4;
    private static final int MAX_CANDIDATES = 64;

    private final boolean enabled;
    private final SemanticRecallRanker ranker;
    @Autowired(required = false) private com.shinianjava.application.studio.StudioCapabilityService capabilities;

    @Autowired
    public ChapterSemanticRecall(ObjectProvider<EmbeddingClient> clients,
                                 @Value("${chapter.recall.mode:auto}") String mode) {
        EmbeddingClient client = clients.getIfAvailable();
        this.enabled = !"lexical".equalsIgnoreCase(mode) && client != null;
        this.ranker = this.enabled ? new SemanticRecallRanker(new CachingEmbeddingClient(client)) : null;
    }

    /** 测试/显式构造。 */
    ChapterSemanticRecall(EmbeddingClient client, boolean enabled) {
        this.enabled = enabled && client != null;
        this.ranker = this.enabled ? new SemanticRecallRanker(new CachingEmbeddingClient(client)) : null;
    }

    public boolean enabled() {
        return enabled;
    }

    record Candidate(Version source, ChapterDigest.Item item) {}

    /** 语义召回；未启用或无候选返回 null（调用方据此回退到字面召回）。 */
    public ChapterContinuationRecall.Result locate(ChapterModel.Input input, List<Version> preceding,
                                                   int position, String author) {
        if (!enabled || preceding.size() < 2) return null;
        // 召回模式随作品篇幅：短篇（short，默认）走字面、省 embedding；长篇（long）才用语义向量。
        String workId = input.context() == null || input.context().basis() == null ? null : input.context().basis().workId();
        if (workId == null || capabilities == null || !"long".equals(capabilities.options(workId).lengthMode())) return null;
        var earlier = preceding.subList(0, preceding.size() - 1);
        var candidates = new ArrayList<Candidate>();
        for (Version source : earlier) {
            ChapterDigest digest = ChapterContinuationRecall.digest(input, source);
            if (digest == null || digest.items().isEmpty()) continue;
            for (ChapterDigest.Item item : digest.items()) {
                candidates.add(new Candidate(source, item));
                if (candidates.size() >= MAX_CANDIDATES) break;
            }
            if (candidates.size() >= MAX_CANDIDATES) break;
        }
        if (candidates.isEmpty()) return null;
        var excerpts = rankAndRead(buildQuery(input, preceding, author), candidates);
        if (excerpts.isEmpty()) return null;
        var matches = new ArrayList<RecallMatch>();
        for (var excerpt : excerpts) {
            Ref ref = excerpt.source().source();
            if (matches.stream().noneMatch(m -> m.source().equals(ref))) {
                matches.add(new RecallMatch(ref, List.of("SEMANTIC")));
            }
        }
        return new ChapterContinuationRecall.Result(List.copyOf(matches), List.copyOf(excerpts),
                excerpts.size() >= MAX_EXCERPTS);
    }

    /** 语义排序候选条目 → 回原文截取校验过的 excerpt（不依赖 Input，便于单测）。 */
    List<ChapterContinuationRecall.Excerpt> rankAndRead(String query, List<Candidate> candidates) {
        if (query == null || query.isBlank() || candidates == null || candidates.isEmpty()) return List.of();
        var fragments = new ArrayList<SemanticRecallRanker.Fragment>();
        for (int i = 0; i < candidates.size(); i++) {
            fragments.add(new SemanticRecallRanker.Fragment(Integer.toString(i), candidates.get(i).item().text(),
                    candidates.get(i)));
        }
        var scored = ranker.rank(query, fragments, Math.min(candidates.size(), MAX_EXCERPTS));
        var excerpts = new ArrayList<ChapterContinuationRecall.Excerpt>();
        var usedSpans = new HashSet<String>();
        for (var hit : scored) {
            Candidate candidate = (Candidate) hit.fragment().payload();
            for (ChapterDigest.Evidence evidence : candidate.item().evidence()) {
                if (excerpts.size() >= MAX_EXCERPTS) return List.copyOf(excerpts);
                String key = candidate.source().chapterId() + "@" + candidate.source().version()
                        + "#" + evidence.start() + "-" + evidence.end();
                if (!usedSpans.add(key)) continue;
                var excerpt = read(candidate.source(), evidence);
                if (excerpt != null) excerpts.add(excerpt);
            }
        }
        return List.copyOf(excerpts);
    }

    private static ChapterContinuationRecall.Excerpt read(Version source, ChapterDigest.Evidence evidence) {
        try {
            var range = ChapterSourceRange.read(source, evidence.start(), evidence.end() - evidence.start());
            if (range.end() != evidence.end()) return null;
            var sourceRange = new SourceRange(new Ref(source.chapterId(), source.version()),
                    ChapterDigest.hash(source), range.start(), range.end());
            return new ChapterContinuationRecall.Excerpt(sourceRange, range.content());
        } catch (IllegalArgumentException invalidRange) {
            return null;
        }
    }

    private static String buildQuery(ChapterModel.Input input, List<Version> preceding, String author) {
        var builder = new StringBuilder(author == null ? "" : author);
        if (input.context() != null && input.context().outline() != null) {
            builder.append('\n').append(input.context().outline().content());
        }
        String last = preceding.get(preceding.size() - 1).content();
        builder.append('\n').append(last.length() > 500 ? last.substring(last.length() - 500) : last);
        return builder.toString();
    }
}
