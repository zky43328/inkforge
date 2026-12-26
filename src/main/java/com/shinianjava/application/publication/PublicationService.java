package com.shinianjava.application.publication;

import com.shinianjava.application.persistence.OperationJournal;

import com.shinianjava.agent.skill.*;
import com.shinianjava.agent.routing.platform.*;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;

/** Explicit choices and semantic answers. Lock order: requirements -> conversation -> operations -> snapshot. */
@Service
public final class PublicationService {
    private final WorkService works;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final WritingSnapshotService snapshots;
    private final PlatformProfileCatalog catalog;
    private final PublicationOperations operations;
    private final PlatformSelectionInterpreter interpreter;
    private OperationJournal journal;
    @Autowired(required=false)
    public void useOperationJournal(OperationJournal journal){this.journal=journal;}

    public PublicationService(WorkService works, WorkConversationService conversations, WorkRequirementService requirements,
                              WritingSnapshotService snapshots, PlatformProfileCatalog catalog) {
        this(works, conversations, requirements, snapshots, catalog, 1024);
    }
    public PublicationService(WorkService works, WorkConversationService conversations, WorkRequirementService requirements,
                              WritingSnapshotService snapshots, PlatformProfileCatalog catalog, int capacity) {
        this(works, conversations, requirements, snapshots, catalog, null, capacity);
    }
    @Autowired
    public PublicationService(WorkService works, WorkConversationService conversations, WorkRequirementService requirements,
                              WritingSnapshotService snapshots, PlatformProfileCatalog catalog, PlatformSelectionInterpreter interpreter) {
        this(works, conversations, requirements, snapshots, catalog, interpreter, 1024);
    }
    public PublicationService(WorkService works, WorkConversationService conversations, WorkRequirementService requirements,
                              WritingSnapshotService snapshots, PlatformProfileCatalog catalog, PlatformSelectionInterpreter interpreter, int capacity) {
        this.works = works; this.conversations = conversations; this.requirements = requirements;
        this.snapshots = snapshots; this.catalog = catalog; this.operations = new PublicationOperations(capacity);
        this.interpreter = interpreter;
    }
    public PublicationSetup setup(String work, String conversation) {
        return withCurrent(work, conversation, required -> {
            var history = snapshots.getOutlineHistory(work);
            return snapshots.commitIfOutlineHistoryUnchanged(work, history, () -> {
                var accepted = snapshots.getCurrentAcceptedOutline(work);
                var pending = snapshots.getLatestPendingOutline(work);
                var selected = snapshots.getCurrentPlatformSelection(work);
                PlatformSelection.SkillBinding skill = null;
                if (selected != null) {
                    try { skill = binding(catalog.load(selected.profileId())); }
                    catch (IllegalArgumentException unsupportedSavedProfile) { /* Require a supported replacement. */ }
                }
                String stage = accepted == null ? "REQUIRE_OUTLINE" : selected == null ? "SELECT_PLATFORM"
                        : !selected.skill().equals(skill) ? "RECONFIRM_SKILL" : "READY_FOR_CHAPTER_SETUP";
                String question = switch (stage) {
                    case "REQUIRE_OUTLINE" -> "请先审阅并明确采用大纲";
                    case "SELECT_PLATFORM" -> PlatformSelectionInput.QUESTION;
                    case "RECONFIRM_SKILL" -> "当前写作规则已变化，请确认配置后用于后续创作";
                    default -> "平台配置已准备，可进入后续生成模式与章节设置";
                };
                return new PublicationSetup(stage, new PublicationSetup.Basis(accepted == null ? null : accepted.version(),
                        required.version(), selected == null ? 0 : selected.revision(), pending == null ? null : pending.version()),
                        selected, question, catalog.options(), skill);
            });
        });
    }
    public PublicationResult select(String work, String conversation, PublicationRequest request) {

        if(journal==null)return selectInternal(work,conversation,request);
        conversations.getForWork(work,conversation);validate(request);operations.useJournal(journal);
        try{return journal.execute("PUBLICATION",work,conversation,request.operationId(),request,request.input().sourceMessageIndex(),PublicationResult.class,
                value->"FAILED".equals(value.outcome()) && (value.error()==null || !"COMMIT_RESULT_UNKNOWN".equals(value.error().code())),
                ()->selectInternal(work,conversation,request)).forId(request.operationId());}
        finally{operations.forget(work,conversation,request.operationId());}

    }
    public PublicationResult selectInternal(String work, String conversation, PublicationRequest request) {
        conversations.getForWork(work, conversation);
        validate(request);
        synchronized (operations) {
            var prior = operations.find(work, conversation, request);
            if (prior != null) return operations.response(prior, request.operationId(), true);
        }
        if ("MESSAGE".equals(request.input().type())) return selectMessage(work, conversation, request);
        LoadedSkill loaded;
        try { loaded = catalog.load(request.input().profileId()); }
        catch (IllegalArgumentException unsupported) { throw new PublicationFailure(400, "UNSUPPORTED_PROFILE", "REQUEST"); }
        return withCurrent(work, conversation, required -> {
            synchronized (operations) {
                var prior = operations.find(work, conversation, request);
                if (prior != null) return operations.response(prior, request.operationId(), true);
                var history = snapshots.getOutlineHistory(work);
                return snapshots.commitIfOutlineHistoryUnchanged(work, history, () -> {
                    var accepted = snapshots.getCurrentAcceptedOutline(work);
                    var selected = snapshots.getCurrentPlatformSelection(work);
                    long revision = selected == null ? 0 : selected.revision();
                    if (accepted == null) throw new PublicationFailure(409, "OUTLINE_REQUIRED", "PREPARE");
                    if (accepted.version() != request.expectedOutlineVersion()
                            || required.version() != request.expectedRequirementVersion()
                            || revision != request.expectedSelectionRevision())
                        throw new PublicationFailure(409, "BASIS_CHANGED", "PREPARE");
                    var operation = operations.begin(work, conversation, request);
                    return saveChoice(work, conversation, request, history, selected, loaded, operation);
                });
            }
        });
    }
    private record Frozen(PlatformSelectionInput input, List<OutlineVersion> history, PlatformSelection selection) {}
    private record Preparation(Frozen frozen, PublicationOperations.Operation operation, PublicationResult replay) {}
    private PublicationResult selectMessage(String work, String conversation, PublicationRequest request) {
        if (interpreter == null) throw new PublicationFailure(400, "INPUT_MODE_NOT_AVAILABLE", "REQUEST");
        Preparation prepared = withCurrent(work, conversation, required -> {
            synchronized (operations) {
                var prior = operations.find(work, conversation, request);
                if (prior != null) return new Preparation(null, null, operations.response(prior, request.operationId(), true));
                var history = snapshots.getOutlineHistory(work);
                return snapshots.commitIfOutlineHistoryUnchanged(work, history, () -> {
                    var accepted = snapshots.getCurrentAcceptedOutline(work);
                    var selected = snapshots.getCurrentPlatformSelection(work);
                    long revision = selected == null ? 0 : selected.revision();
                    if (accepted == null) throw new PublicationFailure(409, "OUTLINE_REQUIRED", "PREPARE");
                    if (accepted.version() != request.expectedOutlineVersion() || required.version() != request.expectedRequirementVersion()
                            || revision != request.expectedSelectionRevision()) throw new PublicationFailure(409, "BASIS_CHANGED", "PREPARE");
                    var messages = conversations.getMessages(work, conversation);
                    int index = request.input().sourceMessageIndex();
                    if (index < 0 || index != messages.size() - 1 || !"user".equals(messages.get(index).role()))
                        throw new PublicationFailure(400, "INVALID_SOURCE", "PREPARE");
                    var input = new PlatformSelectionInput(work, conversation, PlatformSelectionInput.QUESTION,
                            catalog.options().stream().map(o -> new PlatformSelectionInput.Option(o.profileId(), o.label(), o.description())).toList(),
                            messages, index, accepted.version(), required.version(), revision, selected == null ? null : selected.profileId());
                    var operation = operations.begin(work, conversation, request);
                    var pending = snapshots.getLatestPendingOutline(work);
                    operation.interpretation = new PublicationResult.Interpretation(PlatformSelectionDecision.SCHEMA_VERSION,
                            PlatformSelectionInterpreter.PROMPT_VERSION, interpreter.modelName(), index,
                            new PublicationSetup.Basis(accepted.version(), required.version(), revision, pending == null ? null : pending.version()), null);
                    return new Preparation(new Frozen(input, history, selected), operation, null);
                });
            }
        });
        if (prepared.replay() != null) return prepared.replay();
        var frozen = prepared.frozen(); var operation = prepared.operation();
        try {
            // All business locks were released by preparation. No model call is made during commit.
            var decision = interpret(frozen.input());
            synchronized (operations) {
                var prior = operation.interpretation;
                operation.interpretation = new PublicationResult.Interpretation(prior.schemaVersion(), prior.promptVersion(),
                        prior.modelName(), prior.sourceMessageIndex(), prior.basis(), decision);
            }
            return requirements.commitIfRequirementsUnchanged(work, frozen.input().requirementVersion(), () ->
                    conversations.commitIfMessagesUnchanged(work, conversation, frozen.input().messages(),
                            frozen.input().sourceMessageIndex(), () -> {
                        synchronized (operations) {
                            return snapshots.commitIfOutlineHistoryUnchanged(work, frozen.history(), () -> {
                                if (!Objects.equals(frozen.selection(), snapshots.getCurrentPlatformSelection(work)))
                                    throw new PublicationFailure(409, "BASIS_CHANGED", "COMMIT");
                                if (decision.action() == PlatformSelectionDecision.Action.ASK_DETAILS) {
                                    String quote = frozen.input().messages().get(frozen.input().sourceMessageIndex()).content();
                                    if (quote.length() > 1000) quote = quote.substring(0, 1000) + "…";
                                    return operations.finish(operation, new PublicationResult(request.operationId(), "ASK_DETAILS", null,
                                            "你本次提到：“" + quote + "”。本次保持原设置。请明确选择知乎通用、女频或男频；若还有改稿、条件或暂不选择的意思，请一并说明。", null));
                                }
                                return saveChoice(work, conversation, request, frozen.history(), frozen.selection(),
                                        catalog.load(decision.profileId()), operation);
                            });
                        }
                    }));
        } catch (PlatformInterpretationException failure) {
            return operations.finish(operation, PublicationResult.failed(request.operationId(),
                    new PublicationFailure("INPUT_BUDGET_EXCEEDED".equals(failure.code()) ? 413 : 502, failure.code(), "INTERPRET")));
        } catch (PublicationFailure failure) {
            return operations.finish(operation, PublicationResult.failed(request.operationId(), failure));
        } catch (ResponseStatusException | IllegalStateException basisChanged) {
            return operations.finish(operation, PublicationResult.failed(request.operationId(), new PublicationFailure(409, "BASIS_CHANGED", "COMMIT")));
        } catch (RuntimeException unexpected) {
            return operations.finish(operation, PublicationResult.failed(request.operationId(), new PublicationFailure(502, "MODEL_CALL_FAILED", "INTERPRET")));
        }
    }
    private PlatformSelectionDecision interpret(PlatformSelectionInput input) {
        try {
            var prepared=input.withMemory(conversations.prepareMemory(input.workId(),input.conversationId(),input.messages()));
            return PlatformSelectionValidator.validate(input, interpreter.interpret(prepared));
        } catch (PlatformInterpretationException diagnosed) { throw diagnosed; }
        catch (RuntimeException unexpected) { throw new PlatformInterpretationException("MODEL_CALL_FAILED"); }
    }
    /** Called only inside the shared requirements -> conversation -> operations -> snapshot guard. */
    private PublicationResult saveChoice(String work, String conversation, PublicationRequest request, List<OutlineVersion> history,
            PlatformSelection selected, LoadedSkill loaded, PublicationOperations.Operation operation) {
        var skill = binding(loaded);
        if (selected != null && selected.profileId().equals(loaded.profileId()) && selected.skill().equals(skill))
            return operations.finish(operation, new PublicationResult(request.operationId(), "UNCHANGED", selected,
                    "当前已使用该配置，本次没有新增修订", null));
        long revision = selected == null ? 0 : selected.revision();
        var proposed = new PlatformSelection(work, revision + 1, loaded.platformId(), loaded.profileId(), skill,
                request.expectedOutlineVersion(), request.expectedRequirementVersion(), new PlatformSelection.Source(
                        request.input().type(), conversation, request.input().sourceMessageIndex(), request.operationId()));
        try {
            var saved = snapshots.selectPlatformIfUnchanged(work, history, revision, proposed);
            return operations.finish(operation, new PublicationResult(request.operationId(), "SELECTED", saved,
                    "平台配置已保存；正文仍需后续生成与审阅", null));
        } catch (IOException failure) {
            return operations.finish(operation, PublicationResult.failed(request.operationId(), new PublicationFailure(500, "PLATFORM_SAVE_FAILED", "COMMIT")));
        } catch (RuntimeException unknown) {
            return operations.finish(operation, PublicationResult.failed(request.operationId(), new PublicationFailure(500, "COMMIT_RESULT_UNKNOWN", "COMMIT")));
        }
    }
    public List<PlatformSelection> history(String work, String conversation) {
        requireWork(work); conversations.getForWork(work, conversation);
        return snapshots.getPlatformSelections(work);
    }
    public PublicationResult get(String work, String conversation, String id) {
        requireWork(work); conversations.getForWork(work, conversation);
        if (id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))
            throw new PublicationFailure(400, "INVALID_REQUEST", "QUERY");
        return journal==null?operations.get(work, conversation, id):journal.read("PUBLICATION",work,conversation,id,PublicationResult.class).forId(id);
    }
    private <T> T withCurrent(String work, String conversation, Function<WorkRequirementSnapshot, T> action) {
        requireWork(work);
        if (conversation != null) conversations.getForWork(work, conversation);
        try {
            var required = requirements.getSnapshot(work);
            return requirements.commitIfRequirementsUnchanged(work, required.version(), () -> {
                if (conversation == null) return action.apply(required);
                var messages = conversations.getMessages(work, conversation);
                return conversations.commitIfMessagesUnchanged(work, conversation, messages, () -> action.apply(required));
            });
        } catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() == 409) throw new PublicationFailure(409, "BASIS_CHANGED", "PREPARE");
            throw failure;
        } catch (IllegalStateException basisChanged) {
            throw new PublicationFailure(409, "BASIS_CHANGED", "PREPARE");
        }
    }
    private void requireWork(String work) {
        if (works.getById(work) == null) throw new PublicationFailure(404, "NOT_FOUND", "RESOURCE");
    }
    private static PlatformSelection.SkillBinding binding(LoadedSkill skill) {
        return new PlatformSelection.SkillBinding(skill.skillId(), skill.version(), skill.bundleSha256(),
                skill.resources().stream().map(r -> new PlatformSelection.Resource(r.path(), r.sha256(), r.bytes())).toList());
    }
    private static void validate(PublicationRequest request) {
        if (request == null || request.operationId() == null || !request.operationId().matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                || request.expectedOutlineVersion() == null || request.expectedOutlineVersion() < 1
                || request.expectedRequirementVersion() == null || request.expectedRequirementVersion() < 0
                || request.expectedSelectionRevision() == null || request.expectedSelectionRevision() < 0
                || request.input() == null)
            throw new PublicationFailure(400, "INVALID_REQUEST", "REQUEST");
        if ("OPTION".equals(request.input().type())) {
            if (request.input().profileId() == null || request.input().profileId().isBlank() || request.input().sourceMessageIndex() != null)
                throw new PublicationFailure(400, "INVALID_REQUEST", "REQUEST");
        } else if ("MESSAGE".equals(request.input().type())) {
            if (request.input().profileId() != null || request.input().sourceMessageIndex() == null || request.input().sourceMessageIndex() < 0)
                throw new PublicationFailure(400, "INVALID_REQUEST", "REQUEST");
        } else
            throw new PublicationFailure(400, "INVALID_REQUEST", "REQUEST");
    }
}
