package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.DialogueTool;
import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.application.memory.ChapterNoteService;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.memory.chapter.ChapterNote;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

import java.util.LinkedHashMap;
import java.util.Set;

import static com.shinianjava.agent.tool.memory.MemoryToolJson.*;

@Component
@Profile("mysql")
public final class ChapterNoteTool implements DialogueTool {
    private final ChapterNoteService notes;

    public ChapterNoteTool(ChapterNoteService notes) {
        this.notes = notes;
    }

    public ToolExecutor bind(DialogueContext context) {
        String work = context.work().id();
        return new ToolExecutor() {
            private final LinkedHashMap<Integer, ChapterNoteService.View> read = new LinkedHashMap<>();

            @Override
            public ToolDefinition definition() {
                return new ToolDefinition("read_chapter_note",
                        "按章序查看本作品采用章的笔记及出处。按引用的 start 和 end 用 read_chapter_source 核对同一章版原文。笔记缺失时使用有效采用原文。",
                        """
                        {"type":"object","properties":{"position":{"type":"integer","minimum":1}},"required":["position"],"additionalProperties":false}
                        """);
            }

            @Override
            public Result execute(String args) {
                int position;
                try {
                    position = integer(object(args, Set.of("position")), "position", 1, Integer.MAX_VALUE);
                } catch (JacksonException | IllegalArgumentException invalidInput) {
                    return invalid();
                }
                verifyBasis();
                var view = read.computeIfAbsent(position, key -> notes.inspect(work, key));
                var out = JSON.valueToTree(view);
                if (out instanceof tools.jackson.databind.node.ObjectNode object) {
                    object.put("protocol", ChapterNote.PROTOCOL);
                }
                return new Result("OK", JSON.writeValueAsString(out));
            }

            @Override
            public void verifyBasis() {
                for (var entry : read.entrySet()) {
                    if (!entry.getValue().equals(notes.inspect(work, entry.getKey()))) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "章节笔记或采用依据已变化，请重新回查");
                    }
                }
            }
        };
    }
}
