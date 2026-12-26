package com.shinianjava.agent.prompt;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** Immutable prompt resources for this application build. */
public enum BuiltinPrompt {
    MEMORY_ACTION("memory/correction", "memory-action-2"),
    MEMORY_CORRECTION("memory/correction", "memory-correction-3"),
    CHAPTER_NOTE_CORRECTION("memory/correction", "chapter-note-correction-1"),
    CHAPTER_NOTE("memory/chapter", "chapter-note-1"),
    CHAPTER_KNOWLEDGE("memory/chapter", "chapter-knowledge-1"),
    CHAPTER_DIGEST("memory/chapter", "chapter-digest-7"),
    CONVERSATION_DIGEST("memory/conversation", "conversation-digest-1"),
    CHAPTER_ACTION("chapter/action", "chapter-action-4"),
    CHAPTER_GENERATE("chapter/generate", "chapter-generate-8"),
    STUDIO_DOMAIN("studio/domain", "studio-domain-10"),
    OUTLINE_LEGACY("outline/legacy-routing", "outline-legacy-routing-1"),
    OUTLINE_UNDERSTANDING("outline/understanding", "outline-understanding-i06-6"),
    WORK_REPLY("discussion/reply", "work-reply-1"),
    PLATFORM_SELECTION("publication/selection", "platform-selection-2"),
    OUTLINE_DISCUSSION("outline/discussion", "outline-discussion-3"),
    REQUIREMENT_ANSWER("requirements/answer", "requirement-answer-2"),
    CREATIVE_TURN("discussion/creative-turn", "creative-turn-9", "CURRENT_AUTHOR_INDEX"),
    OUTLINE_QUESTION("outline/question", "readonly-outline-v1"),
    OUTLINE_PROPOSAL("outline/proposal", "outline-proposal-v1"),
    OUTLINE_FIRST("outline/first", "outline-first-3"),
    OUTLINE_REVISION("outline/revision", "outline-revision-3"),
    DEFAULT_CHAT("discussion/default", "default-chat-1"),
    STUDIO_DISCUSSION("studio/discussion", "studio-discussion-9");

    private static final int MAX_BYTES = 131072;
    private final String version;
    private final String path;
    private final String text;

    BuiltinPrompt(String task, String version, String... requiredTokens) {
        boolean dialoguePolicy = switch (task) {
            case "chapter/action", "studio/domain", "discussion/reply", "outline/discussion",
                 "discussion/creative-turn", "studio/discussion" -> true;
            default -> false;
        };
        boolean memoryPolicy = switch(task) {
            case "chapter/action","chapter/generate","studio/domain","outline/understanding","outline/discussion",
                 "requirements/answer","discussion/creative-turn","outline/first","outline/revision","studio/discussion","publication/selection" -> true;
            default -> false;
        };
        this.version = (dialoguePolicy ? version + "+dialogue-behavior-1" : version)+(memoryPolicy?"+conversation-memory-1":"");
        this.path = "/prompts/" + task + "/" + version + ".md";
        try (var input = BuiltinPrompt.class.getResourceAsStream(path)) {
            String base = read(input, path, requiredTokens);
            if (dialoguePolicy) {
                String policyPath = "/prompts/shared/dialogue-behavior-1.md";
                try (var policy = BuiltinPrompt.class.getResourceAsStream(policyPath)) {
                    base += "\n\n" + read(policy, policyPath);
                }
            }
            if(memoryPolicy) {
                String policyPath="/prompts/shared/conversation-memory-1.md";
                try(var policy=BuiltinPrompt.class.getResourceAsStream(policyPath)){base+="\n\n"+read(policy,policyPath);}
            }
            this.text = base;
        } catch (IOException failure) {
            throw new IllegalStateException("无法读取 Prompt 资源 " + path, failure);
        }
    }

    static String read(InputStream input, String path, String... requiredTokens) throws IOException {
        if (input == null) throw new IllegalStateException("缺少 Prompt 资源 " + path);
        byte[] bytes = input.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new IllegalStateException("Prompt 资源超过上限 " + path);
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (text.isBlank()) throw new IllegalStateException("Prompt 资源为空 " + path);
        for (String token : requiredTokens) {
            if (!text.contains(token)) throw new IllegalStateException("Prompt 资源缺少占位符 " + token + "，路径 " + path);
        }
        return text;
    }

    public String version() { return version; }
    public String path() { return path; }
    public String text() { return text; }
}
