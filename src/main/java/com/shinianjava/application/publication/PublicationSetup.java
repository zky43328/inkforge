package com.shinianjava.application.publication;

import com.shinianjava.writing.platform.PlatformSelection;
import java.util.List;

public record PublicationSetup(String stage, Basis basis, PlatformSelection selection, String question,
                               List<PlatformProfileCatalog.Option> options, PlatformSelection.SkillBinding skill) {
    public record Basis(Integer acceptedOutlineVersion, long requirementVersion, long selectionRevision,
                        Integer pendingOutlineVersion) {}
    public PublicationSetup { options = List.copyOf(options); }
}
