package com.shinianjava.agent.harness;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.agent.context.StudioTurnResources;
import static com.shinianjava.agent.context.StudioTurnResources.Purpose.REFERENCE;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.tool.outline.AcceptedOutlineTool;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.requirement.WorkRequirement;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public final class DialogueAgent {
    private static final int MAX_INPUT_BYTES = 131072;
    private record Facts(String idea, List<WorkRequirement> requirements, OutlineVersion displayedOutline,
                         Integer acceptedOutlineVersion, DiscussionTask.Guidance internalTask,
                         ConversationMemory.Window memory) {}
    private final ObjectMapper json = new ObjectMapper();
    private final ToolLoop loop;
    private final ModelClient model;
    private final List<DialogueTool> tools;

    public DialogueAgent(@Qualifier("readonlyToolLoop") ToolLoop loop, ModelClient model, List<DialogueTool> tools) {
        this.loop = loop;
        this.model = model;
        this.tools = List.copyOf(tools);
    }

    public boolean supported() { return model.supportsToolCalling()
            && (!tools.isEmpty() || !StudioTurnResources.discussionTools().isEmpty()); }

    /** User-facing reply; a plain response has no fabricated tool trace. */
    public record Response(String text, ToolLoop.Result toolResult, Runnable basisCheck) {
        public Response(String text, ToolLoop.Result toolResult) { this(text, toolResult, () -> {}); }
        public com.shinianjava.runtime.tool.ToolRunTrace trace() {
            return toolResult == null ? null : toolResult.trace();
        }
    }

    public Response respond(DialogueContext context, DiscussionTask task, Runnable checkBasis) {
        // Asking for clarification needs no retrieval or tool capability.
        if (task != DiscussionTask.CREATIVE_CLARIFICATION && supported()) {
            var allowed = bindTools(context);
            Runnable toolBasis = () -> allowed.values().forEach(ToolExecutor::verifyBasis);
            var result = reply(context, task, () -> { checkBasis.run(); toolBasis.run(); }, allowed);
            return new Response(result.text(), result, toolBasis);
        }
        return new Response(replyWithoutTools(context, task, checkBasis), null);
    }

    public void requireWithinDeadline(Response response) {
        if (response.toolResult() != null) requireWithinDeadline(response.toolResult());
        response.basisCheck().run();
    }

    public ToolLoop.Result reply(DialogueContext context, DiscussionTask discussionTask, Runnable checkBasis) {
        var allowed = bindTools(context);
        return reply(context, discussionTask, () -> { checkBasis.run(); allowed.values().forEach(ToolExecutor::verifyBasis); }, allowed);
    }

    private Map<String, ToolExecutor> bindTools(DialogueContext context) {
        var allowed = new LinkedHashMap<String, ToolExecutor>();
        for (var tool : tools) {
            var executor = tool.bind(context);
            String name = executor.definition().name();
            if (allowed.putIfAbsent(name, executor) != null) throw new IllegalStateException("重复的对话工具 " + name);
        }
        for (var entry : StudioTurnResources.discussionTools().entrySet()) {
            if (allowed.putIfAbsent(entry.getKey(), entry.getValue()) != null)
                throw new IllegalStateException("重复的对话工具 " + entry.getKey());
        }
        return java.util.Collections.unmodifiableMap(allowed);
    }

    private ToolLoop.Result reply(DialogueContext context, DiscussionTask discussionTask, Runnable checkBasis,
                                  Map<String, ToolExecutor> allowed) {
        var target = context.outlines().target();
        var accepted = AcceptedOutlineTool.accepted(context.outlines());
        var messages = discussionMessages(context, discussionTask).stream()
                .map(message -> "user".equals(message.role())
                        ? ToolMessage.user(message.content()) : ToolMessage.assistant(message.content()))
                .toList();
        var versions = new LinkedHashMap<>(Map.of("requirements", context.requirements().version()));
        if (target != null) versions.put("displayedOutline", (long) target.version());
        if (accepted != null) versions.put("acceptedOutline", (long) accepted.version());
        var prompt = BuiltinPrompt.STUDIO_DISCUSSION;
        var task = new ToolLoop.Task(UUID.randomUUID().toString(), context.work().id(), context.conversationId(),
                messages.get(messages.size() - 1).content(), StudioTurnResources.prompt(prompt.text(), REFERENCE), messages, null,
                "studio-discussion", prompt.version(), null, versions);
        return loop.run(task, allowed, checkBasis);
    }

    /** One complete plain-text reply, also available to models without tool calling. */
    public String replyWithoutTools(DialogueContext context, DiscussionTask discussionTask, Runnable checkBasis) {
        var messages = discussionMessages(context, discussionTask);
        checkBasis.run();
        try {
            String reply = model.complete(StudioTurnResources.prompt(BuiltinPrompt.STUDIO_DISCUSSION.text(), REFERENCE), messages,
                    loop.limits().maxOutputTokens()).requireCompleteText();
            checkBasis.run();
            return reply;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INTERRUPTED,
                    "创作讨论请求被中断", e);
        } catch (IOException e) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,
                    "创作讨论请求失败", e);
        }
    }

    private List<ChatMessage> discussionMessages(DialogueContext context, DiscussionTask discussionTask) {
        var accepted = AcceptedOutlineTool.accepted(context.outlines());
        var facts = new Facts(context.work().idea(), context.requirements().requirements(), context.outlines().target(),
                accepted == null ? null : accepted.version(), java.util.Objects.requireNonNull(discussionTask).guidance(),
                context.memory());
        String initial = StudioTurnResources.modelJson(json, facts, REFERENCE);
        long bytes = initial.getBytes(StandardCharsets.UTF_8).length;
        var messages = new ArrayList<ChatMessage>();
        messages.add(new ChatMessage("user", initial));
        for (var message : List.of(context.messages().get(context.messages().size()-1))) {
            bytes += message.content().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_INPUT_BYTES) throw new ToolRunFailure(422, "INPUT_TOO_LARGE", "PREPARE");
            messages.add(message);
        }
        return List.copyOf(messages);
    }

    public void requireWithinDeadline(ToolLoop.Result reply) { loop.requireWithinDeadline(reply); }
}
