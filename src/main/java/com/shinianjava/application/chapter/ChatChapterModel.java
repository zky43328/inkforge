package com.shinianjava.application.chapter;

import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.agent.context.ChapterMemory;
import com.shinianjava.agent.context.StudioTurnResources;
import static com.shinianjava.agent.context.StudioTurnResources.Purpose.REFERENCE;
import static com.shinianjava.agent.context.StudioTurnResources.Purpose.CHAPTER_GENERATION;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.ChapterNote;

import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.PlotPlan;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.nio.charset.StandardCharsets;

@Component
public final class ChatChapterModel implements ChapterModel {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String ACTION_PROMPT = BuiltinPrompt.CHAPTER_ACTION.text();
    private static final String GENERATE_PROMPT = BuiltinPrompt.CHAPTER_GENERATE.text();
    private final ModelClient client; private final int budget; private final int maxInputBytes;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ChapterSemanticRecall semanticRecall;
    public ChatChapterModel(ModelClient client,@Value("${agent.chapter.max-output-tokens:8192}") int budget,
            @Value("${agent.chapter.max-input-bytes:262144}") int maxInputBytes){
        if(budget<=0||maxInputBytes<=0)throw new IllegalArgumentException("章节输入／输出预算必须为正数");
        this.client=client;this.budget=budget;this.maxInputBytes=maxInputBytes;
    }
    public Decision interpret(Input input){
        try{
            JsonNode node;
            try {
                var messages=taskPayload(JSON.writeValueAsString(actionInput(input)),input.messages());
                node=JSON.readTree(client.completeJson(ACTION_PROMPT,messages).requireCompleteText());
            }
            catch(tools.jackson.core.JacksonException e){throw invalid(ModelCallException.FailureCode.INVALID_DECISION_JSON);}
            if(node==null||!node.isObject()||node.size()!=7||!node.path("action").isTextual()||!node.path("quote").isTextual()
                    ||!node.path("explicitAdoption").isBoolean()||!node.path("hasConditions").isBoolean()||!node.path("hasRevisionRequest").isBoolean()
                    ||!node.has("reply")||!node.has("restoreVersion"))throw invalid(ModelCallException.FailureCode.INVALID_DECISION_FIELDS);
            Action action;
            try {action=Action.valueOf(node.get("action").asString());}
            catch(IllegalArgumentException e){throw invalid(ModelCallException.FailureCode.INVALID_DECISION_ACTION);}
            String quote=node.get("quote").asString();
            String author=input.messages().get(input.messages().size()-1).content();
            if(quote.isBlank()||quote.length()>2000||!author.contains(quote))throw invalid(ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE);
            boolean readOnly=action==Action.DISCUSS||action==Action.CLARIFY;
            String reply=node.get("reply").isNull()?null:node.get("reply").isTextual()?node.get("reply").asString():null;
            if(readOnly?(reply==null||reply.isBlank()||reply.length()>2000):!node.get("reply").isNull())throw invalid(ModelCallException.FailureCode.INVALID_DECISION_REPLY);
            Integer restored=null;
            if(action==Action.RESTORE){if(!node.get("restoreVersion").isIntegralNumber()||!node.get("restoreVersion").canConvertToInt()||node.get("restoreVersion").asInt()<1)throw invalid();restored=node.get("restoreVersion").asInt();}
            else if(!node.get("restoreVersion").isNull())throw invalid();
            return new Decision(action,quote,reply,node.get("explicitAdoption").asBoolean(),node.get("hasConditions").asBoolean(),node.get("hasRevisionRequest").asBoolean(),restored);
        }catch(ModelCallException e){throw e.atStage(ModelCallException.Stage.CHAPTER_DECISION);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw invalid().atStage(ModelCallException.Stage.CHAPTER_DECISION);}
        catch(Exception e){throw invalid().atStage(ModelCallException.Stage.CHAPTER_DECISION);}
    }

    @Override public String replyToDiscussion(Input input, Decision decision) {
        String facts=StudioTurnResources.modelJson(JSON, actionInput(input), REFERENCE);
        var messages=taskPayload(facts,input.messages());
        try {
            return client.complete(StudioTurnResources.prompt(BuiltinPrompt.STUDIO_DISCUSSION.text(),REFERENCE),
                    messages,2048).requireCompleteText();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INTERRUPTED,"章节讨论已中断",e);
        } catch (java.io.IOException e) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,"章节讨论请求未完成",e);
        }
    }

    private record ActionInput(ConversationMemory.Window memory, int currentAuthorMessageIndex,
                               Object context, Directory library, Display displayed, Version selected) {}

    private static ActionInput actionInput(Input input) {
        var display=input.displayed();
        var doc=display==null?null:input.library().find(display.chapterId());
        var selected=doc==null?null:doc.find(display.version());
        return new ActionInput(input.memory(),input.messages().size()-1,ChapterMemory.from(input.context(),input.library()),
                input.library().directory(),display,selected);
    }

    public Draft generate(Input input,Decision decision,List<Version> preceding,Version base,int position){
        try{
            // Only the chosen base and adopted predecessors are sent; old rejected drafts are not continuation context.
            var nodes = input.context() == null ? List.<PlotPlan.Node>of() : PlotPlan.read(input.context().outline().content());
            var projection=com.shinianjava.memory.story.StoryProjection.build(
                input.context()==null?(preceding.isEmpty()?"":preceding.get(0).workId()):input.context().basis().workId(),
                input.library().revision(),preceding,input.chapterHistory());
            record OmittedStory(String availability,String reason){}
            Object storyMemory=JSON.writeValueAsBytes(projection).length<=16384?projection:new OmittedStory("OMITTED","STRUCTURED_MEMORY_EXCEEDS_BUDGET_USE_SOURCE_TEXT_OR_DIGESTS");
            Generation request=new Generation(input.context(),input.memory(),decision.action(),preceding,base,position,nodes,"FULL_TEXT",List.of(),storyMemory,null);
            String author=input.messages().get(input.messages().size()-1).content();
            if(!fits(request,author)) {
                var originalOnly=new Generation(input.context(),input.memory(),decision.action(),preceding,base,position,nodes,"FULL_TEXT",List.of(),
                    new OmittedStory("OMITTED","INPUT_BUDGET_PREFER_FULL_SOURCE_TEXT"),null);
                if(fits(originalOnly,author))request=originalOnly;
            }
            List<HistoryEntry> compact = List.of();
            if (!fits(request, author)) {
                var earlier = preceding.subList(0, Math.max(0, preceding.size() - 1));
                var last = preceding.isEmpty() ? List.<Version>of() : List.of(preceding.get(preceding.size() - 1));
                compact = compactHistory(input, earlier, false);
                var omitted = new OmittedStory("OMITTED", "INPUT_BUDGET_USE_CHAPTER_MEMORY");
                request = new Generation(input.context(), input.memory(), decision.action(), last, base, position,
                        nodes, "COMPACT", historyPayload(compact), storyMemory,null);
                if (!fits(request, author)) {
                    request = new Generation(input.context(), input.memory(), decision.action(), last, base, position,
                            nodes, "COMPACT", historyPayload(compact), omitted,null);
                }
                if (!fits(request, author) && compact.stream().anyMatch(entry -> entry.payload() instanceof ChapterNote.Adopted)) {
                    compact = compactHistory(input, earlier, true);
                    request = new Generation(input.context(), input.memory(), decision.action(), last, base, position,
                            nodes, "COMPACT", historyPayload(compact), omitted,null);
                }
                if (!fits(request, author)) throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INPUT_TOO_LARGE,
                        "完整紧邻前章、修改基础稿与必要依据仍超过预算，未调用模型");
            }
            List<RecallMatch> recallMatches = List.of();
            var sentExcerpts = new ArrayList<ChapterContinuationRecall.Excerpt>();
            if (decision.action() == Action.GENERATE && "COMPACT".equals(request.historyMode()) && preceding.size() > 1) {
                var recall = semanticRecall == null ? null : semanticRecall.locate(input, preceding, position, author);
                if (recall == null) recall = ChapterContinuationRecall.locate(input, preceding, position, author);
                recallMatches = recall.matches();
                if (!recallMatches.isEmpty()) {
                    for (var excerpt : recall.excerpts()) {
                        var proposed = new ArrayList<>(sentExcerpts);
                        proposed.add(excerpt);
                        var expanded = request.withRecall(proposed, false);
                        if (fits(expanded, author)) sentExcerpts.add(excerpt);
                    }
                    var expanded = request.withRecall(sentExcerpts, recall.incomplete() || sentExcerpts.size() < recall.excerpts().size());
                    if (fits(expanded, author)) request = expanded;
                }
            }
            var messages=taskPayload(StudioTurnResources.modelJson(JSON,request,CHAPTER_GENERATION),input.messages());
            String wording = request.sourceRecall() == null ? "" : ChapterContinuationRecall.wordingGuidance(request.sourceRecall().excerpts());
            boolean includeWording = !wording.isEmpty() && fits(request, author + wording);
            if (includeWording) messages = List.of(messages.get(0),new ChatMessage("user",wording),messages.get(1));
            String model=client.modelName();long timeout=client.requestTimeoutMillis();
            var node=JSON.readTree(client.completeJson(StudioTurnResources.prompt(GENERATE_PROMPT,CHAPTER_GENERATION),messages,budget).requireCompleteText());
            var usage = new ArrayList<>(compact.stream().map(HistoryEntry::source).toList());
            for (var source : request.preceding()) usage.add(historySource(source, "FULL_TEXT", null));
            var reads = request.sourceRecall() == null ? List.<SourceRange>of() :
                    request.sourceRecall().excerpts().stream().map(ChapterContinuationRecall.Excerpt::source).toList();
            String promptVersion = BuiltinPrompt.CHAPTER_GENERATE.version() + (includeWording ? "+recall-wording-2" : "");
            var info = new ModelInfo(model,timeout,budget,promptVersion,
                    new HistoryUsage(request.historyMode(),usage,recallMatches,reads));
            if (node != null && node.isObject() && node.size() == 1 && node.path("clarification").isTextual()
                    && "COMPACT".equals(request.historyMode()) && decision.action() == Action.GENERATE) {
                String clarification = node.path("clarification").asText();
                if (clarification.isBlank() || clarification.length() > 1000) throw invalid();
                return new Draft(null,null,info,List.of(),clarification);
            }
            if(node==null||!node.isObject()||(node.size()!=2 && !(node.size()==3 && node.has("evidence")))||!node.path("title").isTextual()||!node.path("content").isTextual())throw invalid();
            String title=node.get("title").asString(),content=node.get("content").asString();
            if(title.isBlank()||title.length()>200||content.isBlank()||content.length()>60000)throw invalid();
            var evidence = readEvidence(node.path("evidence"), nodes, content);
            return new Draft(title,content,info,evidence);
        }catch(ModelCallException e){throw e.atStage(ModelCallException.Stage.CHAPTER_GENERATION);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw invalid().atStage(ModelCallException.Stage.CHAPTER_GENERATION);}
        catch(Exception e){throw invalid().atStage(ModelCallException.Stage.CHAPTER_GENERATION);}
    }
    private record Generation(Object context,Object memory,Action action,List<Version> preceding,Version base,
                              int chapterPosition,List<PlotPlan.Node> plotNodes,String historyMode,
                              List<Object> earlierChapterSummaries,Object storyMemory,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                              RecallPayload sourceRecall) {
        Generation withRecall(List<ChapterContinuationRecall.Excerpt> excerpts, boolean incomplete) {
            return new Generation(context,memory,action,preceding,base,chapterPosition,plotNodes,historyMode,
                    earlierChapterSummaries,storyMemory,new RecallPayload(List.copyOf(excerpts),incomplete));
        }
    }
    private record RecallPayload(List<ChapterContinuationRecall.Excerpt> excerpts, boolean incomplete) {}
    private record HistoryEntry(HistorySource source, Object payload) {}

    private List<HistoryEntry> compactHistory(Input input, List<Version> earlier, boolean smallerFallback) {
        var entries = new ArrayList<HistoryEntry>();
        for (var source : earlier) {
            var ref = new Ref(source.chapterId(), source.version());
            var note = input.chapterNotes().get(ref);
            boolean validNote = note != null && note.matches(source);
            ChapterDigest digest = ChapterContinuationRecall.digest(input, source);
            if (validNote && (!smallerFallback || digest == null || JSON.writeValueAsBytes(note).length <= JSON.writeValueAsBytes(digest).length)) {
                entries.add(new HistoryEntry(historySource(source, "NOTE", note.protocol()), note));
            } else if (digest != null) {
                entries.add(new HistoryEntry(historySource(source, "SUMMARY", digest.protocol()), digest));
            } else {
                throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INPUT_TOO_LARGE,
                        "前文超过预算，较早章节缺少当前有效记忆；未调用模型，请先处理章节记忆");
            }
        }
        return entries;
    }

    private static List<Object> historyPayload(List<HistoryEntry> entries) {
        return entries.stream().map(HistoryEntry::payload).toList();
    }

    private static HistorySource historySource(Version source, String mode, String protocol) {
        return new HistorySource(new Ref(source.chapterId(), source.version()), ChapterDigest.hash(source), mode, protocol);
    }

    // A bad optional link must not discard a usable draft or count as a completed plot point.
    private List<PlotPlan.Evidence> readEvidence(JsonNode array, List<PlotPlan.Node> nodes, String content) {
        if (!array.isArray() || array.size() > 100) return List.of();
        var result = new LinkedHashMap<Integer, PlotPlan.Evidence>();
        for (var item : array) {
            var id = item.path("node");
            if (!item.isObject() || item.size()!=2 || !id.isIntegralNumber() || !id.canConvertToInt()
                    || !item.path("quote").isTextual()) continue;
            var link = new PlotPlan.Evidence(id.asInt(),item.path("quote").asString());
            if (PlotPlan.matches(link,nodes,content)) result.putIfAbsent(link.node(),link);
        }
        return List.copyOf(result.values());
    }
    private boolean fits(Object reference,String author) {
        return StudioTurnResources.modelBytes(JSON,reference)+author.getBytes(StandardCharsets.UTF_8).length<=maxInputBytes;
    }
    private List<ChatMessage> taskPayload(String facts,List<ChatMessage> originals){
        var author=originals.get(originals.size()-1);
        long bytes=(long)facts.getBytes(StandardCharsets.UTF_8).length+author.content().getBytes(StandardCharsets.UTF_8).length;
        if(bytes>maxInputBytes)throw ModelCallException.diagnosed(ModelCallException.FailureCode.MODEL_INPUT_TOO_LARGE,"记忆与本轮原话超过预算，未发送请求");
        return List.of(new ChatMessage("user",facts),author);
    }
    private static ModelCallException invalid(){return ModelCallException.diagnosed(ModelCallException.FailureCode.INVALID_DECISION_VALUE,"章节动作或正文结构不符合约定");}
    private static ModelCallException invalid(ModelCallException.FailureCode code){return ModelCallException.diagnosed(code,"章节判断不符合约定，未执行创作操作");}
}
