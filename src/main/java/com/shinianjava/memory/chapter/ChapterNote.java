package com.shinianjava.memory.chapter;

import com.shinianjava.writing.chapter.ChapterModels.Version;

import java.util.List;

/** Text generated from one adopted chapter, with server-resolved source ranges. */
public record ChapterNote(String note, List<Reference> evidence) {
    public static final String PROTOCOL = "chapter-note-1";

    public ChapterNote {
        evidence = List.copyOf(evidence);
    }

    public record Adopted(String workId, String chapterId, int version, String sourceHash,
                          String protocol, String note, List<Reference> evidence) {
        public Adopted {
            evidence = List.copyOf(evidence);
        }

        public boolean matches(Version source) {
            return PROTOCOL.equals(protocol) && workId.equals(source.workId()) && chapterId.equals(source.chapterId())
                    && version == source.version() && sourceHash.equals(ChapterDigest.hash(source))
                    && !note.isBlank() && !evidence.isEmpty();
        }
    }

    public record Reference(String evidenceId, int start, int end) {}
}
