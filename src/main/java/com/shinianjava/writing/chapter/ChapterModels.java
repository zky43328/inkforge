package com.shinianjava.writing.chapter;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Immutable content history; adopted and pending are references, not mutable content statuses. */
public final class ChapterModels {
    private ChapterModels() {}
    public record Ref(String chapterId,int version) {}
    public record Display(String chapterId,Integer version,long revision) {}
    public record Basis(int outlineVersion,long requirementVersion,long selectionRevision,List<Ref> preceding) {
        public Basis { preceding=List.copyOf(preceding); }
    }
    public record HistorySource(Ref source,String sourceHash,String mode,String protocol) {}
    public record SourceRange(Ref source,String sourceHash,int start,int end) {}
    public record RecallMatch(Ref source,List<String> modes) {
        public RecallMatch { modes=List.copyOf(modes); }
    }
    public record HistoryUsage(String mode,List<HistorySource> sources,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) List<RecallMatch> recallMatches,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SourceRange> recallReads) {
        public HistoryUsage(String mode,List<HistorySource> sources) { this(mode,sources,List.of(),List.of()); }
        public HistoryUsage {
            sources=List.copyOf(sources);
            recallMatches=recallMatches==null?List.of():List.copyOf(recallMatches);
            recallReads=recallReads==null?List.of():List.copyOf(recallReads);
        }
    }
    public record ModelInfo(String model,long timeoutMillis,int maxOutputTokens,String promptVersion,HistoryUsage history) {
        public ModelInfo(String model,long timeoutMillis,int maxOutputTokens,String promptVersion) {
            this(model,timeoutMillis,maxOutputTokens,promptVersion,null);
        }
    }
    public record Version(String workId,String chapterId,int version,String title,String content,String changeKind,
            Integer baseVersion,Integer restoredFromVersion,String sourceConversationId,int sourceMessageIndex,
            Basis basis,ModelInfo model,List<PlotPlan.Evidence> evidence) {
        public Version { evidence = evidence == null ? List.of() : List.copyOf(evidence); }
        public Version(String workId,String chapterId,int version,String title,String content,String changeKind,
                       Integer baseVersion,Integer restoredFromVersion,String sourceConversationId,int sourceMessageIndex,
                       Basis basis,ModelInfo model) {
            this(workId,chapterId,version,title,content,changeKind,baseVersion,restoredFromVersion,
                    sourceConversationId,sourceMessageIndex,basis,model,List.of());
        }
    }
    public record Document(String workId,String id,int position,Integer acceptedVersion,Integer pendingVersion,List<Version> versions) {
        public Document { versions=List.copyOf(versions); }
        public Version find(Integer version) { return version==null?null:versions.stream().filter(v->v.version()==version).findFirst().orElse(null); }
        public Version target() { return find(pendingVersion!=null?pendingVersion:acceptedVersion); }
    }
    public record VersionLabel(int version, String title) {}
    public record ChapterLabel(String id, int position, Integer acceptedVersion, Integer pendingVersion,
                               List<VersionLabel> versions) {}
    public record Directory(long revision, List<ChapterLabel> chapters) {}
    public record Library(long revision,List<Document> chapters) {
        // Intent routing needs the available targets, not the prose of every historical draft.
        public Directory directory() {
            return new Directory(revision, chapters.stream().map(doc -> new ChapterLabel(
                    doc.id(), doc.position(), doc.acceptedVersion(), doc.pendingVersion(),
                    doc.versions().stream().map(v -> new VersionLabel(v.version(), v.title())).toList())).toList());
        }
        public Library { chapters=List.copyOf(chapters); }
        public Document find(String id) { return chapters.stream().filter(c->c.id().equals(id)).findFirst().orElse(null); }
    }
}
