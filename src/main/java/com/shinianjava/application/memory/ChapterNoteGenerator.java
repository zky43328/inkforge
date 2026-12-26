package com.shinianjava.application.memory;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

@Component
@Profile("mysql")
public class ChapterNoteGenerator {
    private static final int MAX_INPUT_BYTES = 262144;
    private static final int MAX_NOTE_BYTES = 4096;
    private static final int MAX_EVIDENCE = 12;
    private final ModelClient model;
    private final JsonMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public ChapterNoteGenerator(ModelClient model) {
        this.model = model;
    }

    public ChapterNote generate(Version source) throws IOException, InterruptedException {
        var catalog = new ChapterEvidenceCatalog(source);
        String input = json.writeValueAsString(catalog.segments());
        if (bytes(input) > MAX_INPUT_BYTES) throw new IllegalArgumentException("章节笔记输入超过预算");
        String response = model.completeJson(BuiltinPrompt.CHAPTER_NOTE.text(),
                List.of(new ChatMessage("user", input)), 2048).requireCompleteText();
        return parse(response, catalog);
    }

    public ChapterNote correct(Version source, ChapterNote before, String request) throws IOException, InterruptedException {
        var catalog = new ChapterEvidenceCatalog(source);
        record Input(ChapterNote before, String authorRequest, List<ChapterEvidenceCatalog.Segment> source) {}
        String input = json.writeValueAsString(new Input(before, request, catalog.segments()));
        if (bytes(input) > MAX_INPUT_BYTES) throw new IllegalArgumentException("章节笔记纠正输入超过预算");
        String response = model.completeJson(BuiltinPrompt.CHAPTER_NOTE_CORRECTION.text(),
                List.of(new ChatMessage("user", input)), 2048).requireCompleteText();
        return parse(response, catalog);
    }

    ChapterNote parse(String response, ChapterEvidenceCatalog catalog) {
        if (bytes(response) > 8192) throw new IllegalArgumentException("章节笔记响应超过预算");
        var root = json.readTree(response);
        if (root == null || !root.isObject() || root.size() != 2 || !root.path("note").isTextual()
                || !root.path("evidenceIds").isArray()) {
            throw new IllegalArgumentException("章节笔记必须提供 note 和 evidenceIds");
        }
        String note = root.get("note").asText();
        var ids = root.get("evidenceIds");
        if (note.isBlank() || bytes(note) > MAX_NOTE_BYTES || ids.isEmpty() || ids.size() > MAX_EVIDENCE) {
            throw new IllegalArgumentException("章节笔记正文或引用数量超过范围");
        }
        var used = new HashSet<String>();
        var references = new ArrayList<ChapterNote.Reference>();
        for (var id : ids) {
            if (!id.isTextual() || !used.add(id.asText())) throw new IllegalArgumentException("章节笔记引用无效或重复");
            var evidence = catalog.resolve(id.asText());
            references.add(new ChapterNote.Reference(id.asText(), evidence.start(), evidence.end()));
        }
        return new ChapterNote(note, references);
    }

    private static int bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
