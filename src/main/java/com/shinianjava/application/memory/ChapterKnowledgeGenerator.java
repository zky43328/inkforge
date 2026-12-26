package com.shinianjava.application.memory;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.story.ChapterKnowledge;
import com.shinianjava.memory.story.StoryDelta;
import com.shinianjava.memory.story.StoryIdentityCatalog.Identity;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
@Profile("mysql")
public final class ChapterKnowledgeGenerator {
    private static final int MAX_INPUT_BYTES = 196608;
    private final ModelClient model;
    private final JsonMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public ChapterKnowledgeGenerator(ModelClient model) {
        this.model = model;
    }

    ChapterKnowledge generate(Version source, List<Identity> identities, KnowledgeTransitionContext prior)
            throws IOException, InterruptedException {
        prior.requireSource(source);
        if (identities.size() > 128) throw new IllegalArgumentException("认知身份目录超限");
        var evidence = new ChapterEvidenceCatalog(source);
        var targets = new KnowledgeRetractionCatalog(prior);
        record Input(List<Identity> identities, List<ChapterEvidenceCatalog.Segment> evidenceSegments,
                     List<KnowledgeRetractionCatalog.Target> priorKnowledge) {}
        String input = json.writeValueAsString(new Input(identities, evidence.segments(), targets.targets()));
        if (input.getBytes(UTF_8).length > MAX_INPUT_BYTES) throw new IllegalArgumentException("认知提取输入超限");
        String raw = model.completeJson(BuiltinPrompt.CHAPTER_KNOWLEDGE.text(), List.of(new ChatMessage("user", input)),
                4096).requireCompleteText();
        if (raw.getBytes(UTF_8).length > ChapterDigest.MAX_BYTES) throw new IllegalArgumentException("认知提取输出超限");
        var delta = ChatChapterDigestGenerator.parseStory(json.readTree(raw), source, identities, evidence, targets);
        var result = new ChapterKnowledge(source.workId(), source.chapterId(), source.version(), ChapterDigest.hash(source), delta);
        prior.validateRetractions(source, delta);
        validateIdentities(delta, identities);
        validateUpdates(delta, prior);
        if (!result.matches(source) || json.writeValueAsBytes(result).length > ChapterDigest.MAX_BYTES) {
            throw new IllegalArgumentException("认知提取来源或预算无效");
        }
        return result;
    }

    private static void validateIdentities(StoryDelta delta, List<Identity> identities) {
        for (var person : delta.characters()) {
            var whose = identities.stream().filter(identity -> identity.name().equals(person.name())
                    || identity.aliases().contains(person.name())).toList();
            if (!whose.isEmpty() && whose.stream().noneMatch(identity -> identity.id().equals(person.id()))) {
                throw new IllegalArgumentException("已有知情者必须沿用身份编号");
            }
        }
    }

    private record Slot(String subject, String predicate, String target, String holder) {
        Slot(StoryDelta.Fact fact) { this(fact.subject(), fact.predicate(), fact.target(), fact.holder()); }
    }

    private static void validateUpdates(StoryDelta delta, KnowledgeTransitionContext prior) {
        var updated = new HashSet<Slot>();
        var removed = new HashSet<Slot>();
        for (var fact : delta.facts()) {
            if (fact.change() == StoryDelta.Change.REMOVE) removed.add(new Slot(fact));
        }
        for (var fact : delta.facts()) {
            if (fact.change() != StoryDelta.Change.SET) continue;
            var slot = new Slot(fact);
            if (!updated.add(slot)) throw new IllegalArgumentException("同一知情者的认知条目重复");
            boolean changesOldBelief = prior.entries().stream().anyMatch(entry -> entry.sameSlot(fact)
                    && (!entry.value().equals(fact.value()) || entry.frame() != fact.frame()
                    || !Objects.equals(entry.storyTime(), fact.storyTime())));
            if (changesOldBelief && !removed.contains(slot)) {
                throw new IllegalArgumentException("替换认知前须精确引用被撤回的旧认知");
            }
        }
    }
}
