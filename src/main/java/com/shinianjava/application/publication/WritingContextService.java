package com.shinianjava.application.publication;

import com.shinianjava.agent.context.*;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.function.Function;
import java.util.function.Supplier;

@Service
public final class WritingContextService {
    private final WorkService works;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final WritingSnapshotService snapshots;
    private final PlatformProfileCatalog catalog;
    private final WritingContextAssembler assembler;
    public WritingContextService(WorkService works, WorkConversationService conversations, WorkRequirementService requirements,
                                 WritingSnapshotService snapshots, PlatformProfileCatalog catalog, WritingContextAssembler assembler) {
        this.works = works; this.conversations = conversations; this.requirements = requirements;
        this.snapshots = snapshots; this.catalog = catalog; this.assembler = assembler;
    }
    public WritingContext prepare(String work, String conversation) {
        return withCurrent(work, conversation, Function.identity());
    }
    /** Future chapter saves may use this short guard. Never call a model or do slow work in the callback. */
    public <T> T commitIfCurrent(String work, String conversation, WritingContext prepared, Supplier<T> commit) {
        return withCurrent(work, conversation, current -> {
            if (!current.equals(prepared)) throw new PublicationFailure(409, "BASIS_CHANGED", "COMMIT");
            return commit.get();
        });
    }
    private <T> T withCurrent(String work, String conversation, Function<WritingContext, T> action) {
        var workValue = works.getById(work);
        if (workValue == null) throw new PublicationFailure(404, "NOT_FOUND", "PREPARE");
        conversations.getForWork(work, conversation);
        var required = requirements.getSnapshot(work);
        try {
            return requirements.commitIfRequirementsUnchanged(work, required.version(), () -> {
                var messages = conversations.getMessages(work, conversation);
                return conversations.commitIfMessagesUnchanged(work, conversation, messages, () -> {
                    // Same lock as snapshot writes; both the check and any short commit stay protected.
                    synchronized (snapshots.snapshotLock()) {
                        var outline = snapshots.getCurrentAcceptedOutline(work);
                        if (outline == null) throw new PublicationFailure(409, "OUTLINE_REQUIRED", "PREPARE");
                        var selected = snapshots.getCurrentPlatformSelection(work);
                        if (selected == null) throw new PublicationFailure(409, "PLATFORM_REQUIRED", "PREPARE");
                        com.shinianjava.agent.skill.LoadedSkill skill;
                        try { skill = catalog.load(selected.profileId()); }
                        catch (IllegalArgumentException unsupported) {
                            throw new PublicationFailure(409, "SKILL_RECONFIRM_REQUIRED", "PREPARE");
                        }
                        if (!selected.skill().equals(WritingContextAssembler.binding(skill)))
                            throw new PublicationFailure(409, "SKILL_RECONFIRM_REQUIRED", "PREPARE");
                        return action.apply(assembler.assemble(workValue, outline, required, selected, skill));
                    }
                });
            });
        } catch (ResponseStatusException conflict) {
            if (conflict.getStatusCode().value() == 409)
                throw new PublicationFailure(409, "BASIS_CHANGED", "PREPARE");
            throw conflict;
        }
    }
}
