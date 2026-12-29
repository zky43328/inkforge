package com.shinianjava.application.studio;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.OperationJournal;
import com.shinianjava.application.persistence.WorkflowStore;

import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.context.StudioTurnResources;
import com.shinianjava.agent.harness.DialogueAgent;
import com.shinianjava.agent.harness.ToolRunFailure;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.runtime.tool.ToolRunTrace;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import java.util.function.Supplier;
import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.ReviewOutlineConversationRequest;
import com.shinianjava.application.outline.session.OutlineReviewSessionService;
import com.shinianjava.application.publication.*;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.application.requirement.change.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.*;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.llm.toolcalling.ToolMessage;
import com.shinianjava.writing.chapter.ChapterModels;
import com.shinianjava.agent.tool.studio.StudioAction;
import com.shinianjava.agent.tool.studio.StudioActionLoopRunner;
import com.shinianjava.agent.tool.studio.StudioActionTool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** One author turn; deterministic phase dispatch + semantic domain routing, existing domain policies still authorize writes.
 * Model calls never hold business/state locks. Process-local receipts, bounded and never silently evicted. */
@Service
public final class StudioDialogueService {
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final OutlineVersionService outlines;
    private final CreativeTurnService creative;
    private final RequirementChangeAnswerService answers;
    private final OutlineReviewSessionService reviews;
    private final PublicationService publication;
    private final StudioIntentInterpreter interpreter;
    private final DialogueAgent dialogue;
    private final WorkService works;
    private final StudioCapabilityService capabilities;
    private final Object lock=new Object();
    private final Map<Key,Operation> operations=new HashMap<>();
    private final Map<Scope,State> states=new HashMap<>();
    private com.shinianjava.application.memory.MemoryCorrectionService memoryCorrections;
    @Autowired(required=false)
    public void useMemoryCorrections(com.shinianjava.application.memory.MemoryCorrectionService service){this.memoryCorrections=service;}
    private OperationJournal journal;
    private WorkflowStore database;
    private com.shinianjava.application.chapter.ChapterService chapters;
    @Autowired(required=false)
    public void useChapters(com.shinianjava.application.chapter.ChapterService chapters){this.chapters=chapters;}
    /** 路线B 开关：默认 domain-json（旧行为）；设为 action-loop 才走动作工具 loop。 */
    @Value("${studio.routing:domain-json}")
    private String routingMode="domain-json";
    private StudioActionLoopRunner actionLoopRunner;
    private boolean actionLoopEnabled(){return "action-loop".equals(routingMode);}
    @Autowired(required=false)
    public void useActionLoop(com.shinianjava.llm.ModelClient model){
        this.actionLoopRunner=model==null?null:new StudioActionLoopRunner(model,new ToolLoop.Limits(6,8,2,4096,120000,8192),System::nanoTime);
    }
    @Autowired(required=false)
    public void useDatabase(OperationJournal journal,WorkflowStore database){this.journal=journal;this.database=database;}
    private State stateFor(String work,String conversation){
        var key=new Scope(work,conversation);var local=states.get(key);
        if(database==null)return states.computeIfAbsent(key,k->new State());
        if(local!=null && local.active!=null)return local;
        var saved=database.dialogue(work,conversation);var state=new State();
        if(saved!=null){state.clarification=saved.clarificationId();state.continuation=saved.continuation();}
        // Domain checkpoints are authoritative even if the process stopped before the studio receipt.
        var open=database.openRequirements(work,conversation);
        if(!open.isEmpty()){
            var question=open.get(0);
            if(question.confirmedInput()==null)state.requirementQuestion=question.question();
            else state.continuation=new RequirementChangeAnswerRequest("recovered:"+question.question().id(),question.question().id(),question.confirmedSource());
        }else{state.continuation=null;}
        var waiting=database.waitingClarifications(work,conversation);
        state.clarification=waiting.isEmpty()?null:waiting.get(0).value().id();
        states.put(key,state);return state;
    }
    private void saveState(String work,String conversation,State state){
        if(database!=null)database.save(work,conversation,new WorkflowStore.DialogueState(
                state.requirementQuestion==null?null:state.requirementQuestion.id(),state.clarification,state.continuation));
    }

    public StudioDialogueService(WorkConversationService conversations,WorkRequirementService requirements,
            OutlineVersionService outlines,CreativeTurnService creative,RequirementChangeAnswerService answers,
            OutlineReviewSessionService reviews,PublicationService publication,StudioIntentInterpreter interpreter,
            DialogueAgent dialogue, WorkService works, StudioCapabilityService capabilities) {
        this.conversations=conversations;this.requirements=requirements;this.outlines=outlines;this.creative=creative;
        this.answers=answers;this.reviews=reviews;this.publication=publication;this.interpreter=interpreter;
        this.dialogue=dialogue;this.works=works;this.capabilities=capabilities;
    }
    public StudioTurnResult read(String work,String conversation) {
        conversations.getForWork(work,conversation);
        State state; synchronized(lock){state=stateFor(work,conversation);}
        return snapshot(work,conversation,null,state!=null && state.active!=null?"RUNNING":"READY",null,null,null);
    }
    public StudioTurnResult get(String work,String conversation,String id) {
        conversations.getForWork(work,conversation);
        if(journal!=null){
            return journal.read("STUDIO",work,conversation,id,StudioTurnResult.class);
        }
        synchronized(lock) {
            var op=operations.get(new Key(work,conversation,id));
            if(op==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"没有这次对话的操作记录，请先核对消息与文稿");
            if(op.result!=null)return op.result;
        }
        return snapshot(work,conversation,id,"RUNNING",null,null,null);
    }
    public StudioTurnResult turn(String work,String conversation,StudioTurnRequest request) {
        if(journal==null)return turnInternal(work,conversation,request);
        validate(request);conversations.getForWork(work,conversation);
        try{return journal.execute("STUDIO",work,conversation,request.operationId(),request,null,StudioTurnResult.class,()->turnInternal(work,conversation,request));}
        finally{forget(work,conversation,request.operationId());}
    }
    public StudioTurnResult turnInternal(String work,String conversation,StudioTurnRequest request) {
        validate(request);conversations.getForWork(work,conversation);
        var key=new Key(work,conversation,request.operationId());
        synchronized(lock){var previous=operations.get(key);if(previous!=null)return replay(previous,request);}
        var required=requirements.getSnapshot(work);
        var before=conversations.getMessages(work,conversation);
        var basis=outlines.freezeReview(work);
        var resources=capabilities.resources(work, resolveReference(work, basis, request.reference()));
        Operation operation=requirements.commitIfRequirementsUnchanged(work,required.version(),()->
                conversations.commitIfMessagesUnchanged(work,conversation,before,()->{
                    synchronized(lock) {
                        var previous=operations.get(key);if(previous!=null){replay(previous,request);return previous;}
                        if(request.expectedMessageCount()!=before.size())throw conflict("对话已更新，请先查看最新消息再发送");
                        Integer target=basis.target()==null?null:basis.target().version();
                        if(!Objects.equals(target,request.displayedOutlineVersion()))throw conflict("正在查看的大纲不是当前审阅目标，请先查看最新稿");
                        var state=stateFor(work,conversation);
                        if(state.active!=null)throw conflict("拾念仍在处理上一条消息，请稍候");
                        if(state.continuation!=null)throw conflict("新要求已保存，请先重试未完成的后续步骤");
                        if(operations.size()>=1024)throw conflict("当前运行的对话操作记录已满，请规划持久化后继续");
                        return outlines.commitIfUnchanged(basis,()->{
                            var op=new Operation(request,before.size(),basis,required.version(),state);
                            op.resources=resources;
                            conversations.addUserMessage(work,conversation,request.content());
                            saveState(work,conversation,state);state.active=key;operations.put(key,op);return op;
                        });
                    }
                }));
        synchronized(lock){if(operation.result!=null)return operation.result;}
        try (var scope=operation.resources.open()) {
            State state=operation.state;
            String outcome="COMPLETED";StudioTurnResult.Error error=null;
            if(state.requirementQuestion!=null) {
                var answerRequest=new RequirementChangeAnswerRequest(child(request.operationId()),state.requirementQuestion.id(),operation.source);
                var result=answers.answer(work,conversation,answerRequest);
                state.requirementQuestion=result.outcome()==RequirementChangeAnswerResult.Outcome.CLARIFY?result.question():null;
                if(result.continuationError()!=null) {
                    state.continuation=answerRequest;outcome="PARTIAL";
                    error=new StudioTurnResult.Error(result.continuationError().causeCode(),
                            "新要求已保存，后续步骤未完成："+result.continuationError().detail());
                } else consumeCreative(work,conversation,result.nextTurn(),operation);
            } else if(state.clarification!=null) {
                review(work,conversation,operation,state.clarification);
            } else if(operation.basis.target()==null) {
                var result = creative.advanceForStudio(work, conversation,
                        new CreativeTurnRequest(child(request.operationId()), operation.source), dialogue);
                operation.dialogueTrace = result.dialogueTrace();
                consumeCreative(work, conversation, result, operation);
                if (result.decisionFailureCode() != null) {
                    outcome = "PARTIAL";
                    error = new StudioTurnResult.Error(result.decisionFailureCode().name(),
                            "本轮已继续讨论。执行判断未完成：" + result.decisionFailureCode().description() + "。",
                            ModelCallException.Stage.CREATIVE_DECISION.name(), result.decisionFailureCode().description());
                }
            } else {
                if(actionLoopEnabled() && actionLoopRunner!=null){
                    var loopMessages=conversations.getMessages(work,conversation);
                    var loopSetup=publication.setup(work,conversation);
                    var loopLibrary=chapters==null?null:chapters.read(work);
                    return actionLoopTurn(work,conversation,operation,loopMessages,loopSetup,loopLibrary);
                }
                var messages=conversations.getMessages(work,conversation);
                var setup=publication.setup(work,conversation);
                var library = chapters == null ? null : chapters.read(work);
                var decision=interpreter.interpret(new StudioIntentInterpreter.Input(messages,operation.basis.target(),setup,
                        library == null ? null : library.directory(),request.displayedChapter(),conversations.prepareMemory(work,conversation,messages),memoryCorrections==null?null:memoryCorrections.pending(work,conversation)));
                requireDecision(decision,request.content());
                // This router only selects the domain. Never replace its context by newer author messages.
                requirements.commitIfRequirementsUnchanged(work,operation.requirementVersion,()->
                        conversations.commitIfMessagesUnchanged(work,conversation,messages,()->{outlines.requireUnchanged(operation.basis);return null;}));
                switch(decision.route()) {
                    case OUTLINE_REVIEW -> review(work,conversation,operation,null);
                    case PLATFORM_SELECTION -> {
                        if(setup.basis().acceptedOutlineVersion()==null) reply(work,conversation,"先审阅并采用大纲，然后我会继续和你确认平台。你也可以继续告诉我大纲需要怎样调整。",operation.source);
                        else {
                            var result=publication.select(work,conversation,new PublicationRequest(child(request.operationId()),
                                    setup.basis().acceptedOutlineVersion(),setup.basis().requirementVersion(),setup.basis().selectionRevision(),
                                    new PublicationRequest.Input("MESSAGE",null,operation.source)));
                            if(result.error()!=null){outcome="FAILED";error=new StudioTurnResult.Error(result.error().code(),result.error().message());}
                            else reply(work,conversation,result.message()+(result.receipt()==null?"":chapters==null?"\n当前旧模式未启用章节，请从MySQL工作台继续。":"\n平台配置已保存。准备好后直接告诉我开始写第一章；生成稿仍需你审阅。"),operation.source);
                        }
                    }
                    case CHAPTER -> {
                        if(chapters==null)reply(work,conversation,"章节保存需要MySQL模式，请从MySQL工作台打开作品后继续。",operation.source);
                        else {
                            var result=chapters.execute(work,conversation,new com.shinianjava.application.chapter.ChapterService.Command(
                                    child(request.operationId()),operation.source,request.displayedChapter()));
                            for(var chapter:result.library().chapters()){
                                var pending=chapter.find(chapter.pendingVersion());
                                if(pending!=null && conversation.equals(pending.sourceConversationId())
                                        && pending.sourceMessageIndex()==operation.source) {
                                    operation.draft=new StudioTurnResult.Draft(new StudioTurnResources.ReferenceId("CHAPTER",chapter.id(),pending.version()),
                                            "第 "+chapter.position()+" 章 · 第 "+pending.version()+" 版待审稿");
                                    break;
                                }
                            }
                        }
                    }
                    case MANUSCRIPT -> {
                        return showManuscript(work, conversation, operation, messages);
                    }
                    case MEMORY -> {
                        if(memoryCorrections==null)return discuss(work,conversation,operation,required,messages);
                        StudioTurnResult result=memoryCorrections.execute(work,conversation,request.operationId(),messages,conversations.prepareMemory(work,conversation,messages),
                            action->guardDialogue(work,conversation,operation,messages,action),
                            outcomeValue->commitReply(work,conversation,operation,outcomeValue.text(),null));
                        if(result==null)return discuss(work,conversation,operation,required,messages);
                        markFinished(operation,result);return result;
                    }
                    case CHAT -> {
                        return discuss(work, conversation, operation, required, messages);
                    }
                }
            }
            return finish(work,conversation,operation,outcome,error);
        } catch(RuntimeException failure) {
            if (failure instanceof ToolRunFailure toolFailure) operation.dialogueTrace = toolFailure.trace();
            return finish(work,conversation,operation,"FAILED",error(failure));
        }
    }
    private static final String ACTION_PROMPT = "你是拾念的创作动作助手。请根据作者最新消息，从提供的工具中选择合适的动作；"
            + "生成类动作只会产出待审稿，绝不采用或覆盖正式稿；采用/覆盖类动作你无权执行。"
            + "若作者想采用或定稿，请明确提示其点击「正文」或「大纲」中对应版本的『采用』按钮。若只是闲聊或需要澄清，直接回复文本。";
    /** 路线B：动作工具 loop（生成待审稿 + 只读）。默认关，仅 studio.routing=action-loop 时进入。 */
    private StudioTurnResult actionLoopTurn(String work,String conversation,Operation operation,
            List<ChatMessage> messages,PublicationSetup setup,ChapterModels.Library library){
        String stage=setup.stage();
        if(library!=null && !library.chapters().isEmpty() && "READY_FOR_CHAPTER_SETUP".equals(stage))
            stage=library.chapters().stream().anyMatch(c->c.pendingVersion()!=null)?"REVIEW_CHAPTER":"CONTINUE_CHAPTER";
        var handlers=new HashMap<StudioAction,StudioActionTool.Handler>();
        handlers.put(StudioAction.SHOW_MANUSCRIPT,
                (args,bc)->new ToolExecutor.Result("OK","{\"status\":\"OK\",\"focus\":\"manuscript\"}"));
        if(chapters!=null){
            handlers.put(StudioAction.GENERATE_CHAPTER,(args,bc)->{
                var result=chapters.execute(work,conversation,new com.shinianjava.application.chapter.ChapterService.Command(
                        child(operation.request.operationId())+":gen"+java.util.UUID.randomUUID().toString().substring(0,8),
                        operation.source, operation.request.displayedChapter()));
                for(var chapter:result.library().chapters()){
                    var pending=chapter.find(chapter.pendingVersion());
                    if(pending!=null){
                        operation.draft=new StudioTurnResult.Draft(new StudioTurnResources.ReferenceId("CHAPTER",chapter.id(),pending.version()),
                                "第 "+chapter.position()+" 章 · 第 "+pending.version()+" 版待审稿");
                        break;
                    }
                }
                return new ToolExecutor.Result("OK","{\"status\":\"OK\"}");
            });
        }
        var toolMessages=new ArrayList<ToolMessage>();
        for(var m:messages) toolMessages.add("user".equals(m.role())?ToolMessage.user(m.content()):ToolMessage.assistant(m.content()));
        var task=new ToolLoop.Task(java.util.UUID.randomUUID().toString(),work,conversation,
                messages.get(messages.size()-1).content(),ACTION_PROMPT,List.copyOf(toolMessages),null,
                "studio-action","v1","studio-action-tools-v1",Map.of("requirements",operation.requirementVersion));
        var outcome=actionLoopRunner.run(stage,task,handlers,()->{});
        reply(work,conversation,outcome.text()==null||outcome.text().isBlank()?"好的。":outcome.text(),operation.source);
        return finish(work,conversation,operation,"COMPLETED",null);
    }
    private StudioTurnResult showManuscript(String work, String conversation, Operation op,
                                            List<ChatMessage> messages) {
        var result = guardDialogue(work, conversation, op, messages, () -> {
            var library = chapters == null ? null : chapters.read(work);
            boolean available = library != null && library.chapters().stream().anyMatch(c -> c.acceptedVersion() != null);
            if (available) {
                var display = op.request.displayedChapter();
                if (display == null || display.revision() != library.revision()) {
                    throw conflict("正文已更新，请刷新后查看正式全文");
                }
            }
            String text = available ? "「全文」按章节顺序显示已采用稿。你可以下载 Markdown 或 TXT。"
                    : "还没有已采用的章节。采用第一章后，就可以查看并下载正式全文。";
            return commitReply(work, conversation, op, text, available ? "manuscript" : null);
        });
        markFinished(op, result);
        return result;
    }

    private StudioTurnResult discuss(String work, String conversation, Operation op, WorkRequirementSnapshot required,
                                     List<ChatMessage> messages) {
        var suggestion = dialogue.respond(new DialogueContext(works.getById(work), conversation, required, op.basis, messages, conversations.prepareMemory(work,conversation,messages)),
                    com.shinianjava.agent.harness.DiscussionTask.OUTLINE_DISCUSSION,
                    () -> guardDialogue(work, conversation, op, messages, () -> null));
        op.dialogueTrace = suggestion.trace();
        var result = guardDialogue(work, conversation, op, messages, () -> {
            dialogue.requireWithinDeadline(suggestion);
            return commitReply(work, conversation, op, suggestion.text(), null);
        });
        markFinished(op, result);
        return result;
    }

    private StudioTurnResult commitReply(String work, String conversation, Operation op, String text, String focus) {
        reply(work, conversation, text, op.source);
        var committed = withActivity(snapshot(work, conversation, op.request.operationId(), "COMPLETED", null, op.dialogueTrace, focus),op);
        saveState(work, conversation, op.state);
        return journal == null ? committed : journal.checkpoint(committed);
    }

    private <T> T guardDialogue(String work, String conversation, Operation op,
                                List<ChatMessage> messages, Supplier<T> commit) {
        return requirements.commitIfRequirementsUnchanged(work, op.requirementVersion,
                () -> conversations.commitIfMessagesUnchanged(work, conversation, messages, op.source,
                        () -> outlines.commitIfUnchanged(op.basis, commit)));
    }

    /** Explicit infrastructure retry of the saved checkpoint; no new author utterance, no duplicate confirmation. */
    public StudioTurnResult continueSaved(String work,String conversation,String operationId) {
        if(journal==null)return continueSavedInternal(work,conversation,operationId);
        if(operationId==null || !operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))throw conflict("无效的重试标识");
        conversations.getForWork(work,conversation);
        try{return journal.execute("STUDIO",work,conversation,operationId,java.util.Map.of("continue",true),null,StudioTurnResult.class,
                ()->continueSavedInternal(work,conversation,operationId));}
        finally{forget(work,conversation,operationId);}
    }
    public StudioTurnResult continueSavedInternal(String work,String conversation,String operationId) {
        if(operationId==null || !operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))throw conflict("无效的重试标识");
        conversations.getForWork(work,conversation);
        var key=new Key(work,conversation,operationId);State state;
        synchronized(lock) {
            var previous=operations.get(key);
            if(previous!=null) {
                if(previous.request!=null)throw conflict("操作标识已经用于另一条消息");
                if(previous.result!=null)return previous.result;
                throw conflict("后续步骤仍在处理");
            }
            state=stateFor(work,conversation);
            if(state==null || state.continuation==null || state.active!=null)throw conflict("没有当前可继续的检查点，或仍在处理中");
            if(operations.size()>=1024)throw conflict("对话操作记录已满");
            var op=new Operation(null,state.continuation.sourceMessageIndex(),null,0,state);state.active=key;operations.put(key,op);
        }
        Operation op;synchronized(lock){op=operations.get(key);}
        try {
            var saved=state.continuation;
            var result=answers.answer(work,conversation,new RequirementChangeAnswerRequest(child(operationId),saved.questionId(),saved.sourceMessageIndex()));
            if(result.continuationError()!=null)return finish(work,conversation,op,"PARTIAL",
                    new StudioTurnResult.Error(result.continuationError().causeCode(),result.continuationError().detail()));
            state.continuation=null;consumeCreative(work,conversation,result.nextTurn(),op);
            return finish(work,conversation,op,"COMPLETED",null);
        } catch(RuntimeException e){return finish(work,conversation,op,"FAILED",error(e));}
    }
    private void review(String work,String conversation,Operation op,String clarification) {
        var result=reviews.review(work,conversation,new ReviewOutlineConversationRequest(op.request.displayedOutlineVersion(),null,
                child(op.request.operationId()),op.source,clarification));
        op.state.clarification=result.clarification()!=null && result.clarification().status()
                ==com.shinianjava.conversation.clarification.OutlineClarification.Status.WAITING?result.clarification().id():null;
        var changed=result.review().changedVersion();
        if(changed!=null && changed.status()==OutlineVersionStatus.PENDING_REVIEW)op.draft=outlineDraft(changed);
        if(result.assistantMessage()!=null)return;
        String message=switch(result.review().decision().action()) {
            case ADOPT -> "已采用第 "+changed.version()+" 版大纲。接下来想投哪个平台和频道？目前支持知乎通用、知乎女频、知乎男频，直接告诉我就好。";
            case REVISE -> "按你的意见生成了第 "+changed.version()+" 版待审大纲，可以在「大纲」中查看。之前的版本会保留；看看这次是否符合你的预期。";
            default -> result.review().decision().message();
        };
        reply(work,conversation,message,op.source);
    }
    private void consumeCreative(String work,String conversation,CreativeTurnResult result,Operation operation) {
        if(result==null)return;
        operation.state.requirementQuestion=result.requirementQuestion();
        if(result.outline()!=null){
            operation.draft=outlineDraft(result.outline());
            reply(work,conversation,"第 "+result.outline().version()+" 版大纲已生成，已放入「大纲」供你审阅。哪里不符合预期，直接告诉我；满意后也可以在这里确认采用。",operation.source);
        }
    }
    private void reply(String work,String conversation,String text,int source) {
        var current=conversations.getMessages(work,conversation);
        if(current.size()!=source+1 || !"user".equals(current.get(source).role()))throw conflict("会话已经更新，未追加过时的回复");
        conversations.addAssistantMessage(work,conversation,current.size(),text);
    }
    private StudioTurnResult finish(String work,String conversation,Operation op,String outcome,StudioTurnResult.Error error) {
        String id; synchronized(lock){id=op.state.active==null?null:op.state.active.id();}
        StudioTurnResult result;
        try {result=withActivity(snapshot(work,conversation,id,outcome,error,op.dialogueTrace,null),op);}
        catch(RuntimeException readFailure) {
            result=new StudioTurnResult(id,"FAILED","RECOVERY_REQUIRED",conversations.getMessages(work,conversation),
                    List.of(),null,op.state.continuation!=null,new StudioTurnResult.Error("STATE_READ_FAILED","操作结束，但状态未能完整读取，请刷新核对对话和文稿"));
        }
        if(database!=null){var committed=result;database.commit(work,()->{saveState(work,conversation,op.state);journal.checkpoint(committed);return null;});}
        markFinished(op, result);
        return result;
    }
    private void markFinished(Operation op, StudioTurnResult result) {
        synchronized(lock){op.result=result;op.resources=null;op.state.active=null;}
    }
    private StudioTurnResult snapshot(String work,String conversation,String id,String outcome,StudioTurnResult.Error error,
                                      ToolRunTrace dialogueTrace, String focus) {
        var messages=conversations.getMessages(work,conversation);var basis=outlines.freezeReview(work);var setup=publication.setup(work,conversation);
        State state;synchronized(lock){state=stateFor(work,conversation);}
        String stage=state!=null && state.requirementQuestion!=null?"CONFIRM_REQUIREMENT"
                :state!=null && state.clarification!=null?"CLARIFY_OUTLINE"
                :basis.target()==null?"DISCUSS_IDEA":basis.pendingTarget()!=null?"REVIEW_OUTLINE":setup.stage();
        var library=chapters==null?null:chapters.read(work);
        if(library!=null && !library.chapters().isEmpty() && "READY_FOR_CHAPTER_SETUP".equals(stage))
            stage=library.chapters().stream().anyMatch(c->c.pendingVersion()!=null)?"REVIEW_CHAPTER":"CONTINUE_CHAPTER";
        return new StudioTurnResult(id,outcome,stage,messages,basis.history(),setup,state!=null && state.continuation!=null,error,library,dialogueTrace,focus);
    }
    private StudioTurnResult replay(Operation op,StudioTurnRequest request) {
        if(!Objects.equals(op.request,request))throw conflict("同一次发送的内容与依据不能改变，请核对原结果");
        if(op.result==null)throw conflict("这条消息仍在处理，请稍候核对结果");return op.result;
    }
    private void forget(String work,String conversation,String id){synchronized(lock){
        var key=new Key(work,conversation,id);operations.remove(key);
        var scope=new Scope(work,conversation);var state=states.get(scope);
        if(state!=null && (state.active==null || state.active.equals(key)))states.remove(scope);
    }}
    private static void validate(StudioTurnRequest r) {
        if(r==null || r.operationId()==null || !r.operationId().matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                || r.content()==null || r.content().isBlank() || r.content().length()>2000 || r.expectedMessageCount()==null
                || r.expectedMessageCount()<0 || r.displayedOutlineVersion()!=null && r.displayedOutlineVersion()<1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请提供有效的消息、发送标识和正在查看的依据");
    }
    private static void requireDecision(StudioIntentInterpreter.Decision d,String content) {
        if(d==null || d.route()==null || d.quote()==null || d.quote().isBlank() || !content.contains(d.quote())
                || d.route()==StudioIntentInterpreter.Route.CHAT && (d.reply()==null || d.reply().isBlank()))
            throw new ModelCallException("领域路由依据无效，未执行操作");
    }
    private static StudioTurnResult.Error error(RuntimeException e) {
        if(e instanceof ToolRunFailure f)return new StudioTurnResult.Error(f.code(),
                "讨论未完成。本条消息已保留，可以核对上下文后继续。", f.stage(), null);
        if(e instanceof PublicationFailure p)return new StudioTurnResult.Error(p.code(),p.getMessage(),p.stage(),p.getMessage());
        if(e instanceof ModelCallException m) {
            String stage=switch(m.stage()) {
                case STUDIO_ROUTING -> "工作台领域判断";
                case CREATIVE_DECISION -> "创作讨论判断";
                case OUTLINE_GENERATION -> "大纲生成";
                case CHAPTER_DECISION -> "章节任务判断";
                case CHAPTER_GENERATION -> "章节生成";
                case MEMORY_DECISION -> "记忆任务判断";
                case MEMORY_CORRECTION -> "记忆纠正候选生成";
                default -> "模型处理";
            };
            return new StudioTurnResult.Error(m.failureCode().name(),
                    stage+"未完成："+m.failureCode().description()+"。本条消息已保留，可以继续发送消息。",
                    m.stage().name(),m.failureCode().description());
        }
        return new StudioTurnResult.Error(e instanceof ResponseStatusException?"BASIS_CHANGED":"TURN_FAILED",
                e instanceof ResponseStatusException s?s.getReason():"本次未完成，请核对消息与文稿状态后再继续");
    }
    private static String child(String id){return "studio:"+UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    private StudioTurnResources.DocumentReference resolveReference(String work, OutlineReviewSnapshot basis,
                                                                 StudioTurnResources.ReferenceId id) {
        if(id==null)return null;
        String content;
        String label;
        if("OUTLINE".equals(id.kind()) && id.chapterId()==null){
            var outline=basis.history().stream().filter(item->item.version()==id.version()).findFirst()
                    .orElseThrow(()->conflict("引用的大纲版本不存在于当前作品"));
            content=outline.content();
            label="大纲 · 第 "+outline.version()+" 版";
        }else if("CHAPTER".equals(id.kind()) && id.chapterId()!=null && chapters!=null){
            var chapter=chapters.read(work).find(id.chapterId());
            var version=chapter==null?null:chapter.find(id.version());
            if(version==null)throw conflict("引用的章节版本不存在于当前作品");
            content=version.content();
            label="第 "+chapter.position()+" 章 · 第 "+version.version()+" 版";
        }else throw conflict("无法引用此文稿版本");
        if(content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>49152)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"引用的文稿超过本轮引用预算");
        return new StudioTurnResources.DocumentReference(id,label,content);
    }
    private static StudioTurnResult.Draft outlineDraft(OutlineVersion outline) {
        return new StudioTurnResult.Draft(new StudioTurnResources.ReferenceId("OUTLINE",null,outline.version()),
                "大纲 · 第 "+outline.version()+" 版待审稿");
    }
    private static StudioTurnResult withActivity(StudioTurnResult result, Operation operation) {
        var usage=operation.resources==null?null:operation.resources.usage(operation.dialogueTrace);
        return usage==null && operation.draft==null?result:
                result.withActivity(new StudioTurnResult.Activity(operation.source,usage,operation.draft));
    }
    private static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
    private record Scope(String work,String conversation){}
    private record Key(String work,String conversation,String id){}
    private static final class State {
        volatile Key active;volatile RequirementChangeQuestion requirementQuestion;volatile String clarification;
        volatile RequirementChangeAnswerRequest continuation;
    }
    private static final class Operation {
        final StudioTurnRequest request;final int source;final OutlineReviewSnapshot basis;final long requirementVersion;final State state;
        StudioTurnResult result;
        ToolRunTrace dialogueTrace;
        StudioTurnResources resources;
        StudioTurnResult.Draft draft;
        Operation(StudioTurnRequest request,int source,OutlineReviewSnapshot basis,long requirementVersion,State state){
            this.request=request;this.source=source;this.basis=basis;this.requirementVersion=requirementVersion;this.state=state;
        }
    }
}
