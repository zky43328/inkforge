package com.shinianjava.writing.chapter;

import com.shinianjava.writing.chapter.ChapterModels.Library;
import com.shinianjava.writing.outline.OutlineVersion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Build the view from the same immutable heads as the manuscript. Drafts never advance progress. */
public record PlotProgress(int outlineVersion, List<Item> items, List<Integer> needsReview) {
    public record Link(String chapterId, int position, int version, String quote) {}
    public record Item(int number, String text, List<Link> links) {}

    public static PlotProgress from(OutlineVersion outline, Library library, long requirements, long selection) {
        var nodes = PlotPlan.read(outline.content());
        Map<Integer, List<Link>> links = new HashMap<>();
        var review = new ArrayList<Integer>();
        var preceding = new ArrayList<ChapterModels.Ref>();
        boolean current = true;
        for (var doc : library.chapters()) {
            var adopted = doc.find(doc.acceptedVersion());
            if (adopted == null) continue;
            var basis = adopted.basis();
            current = current && basis.outlineVersion() == outline.version()
                    && basis.requirementVersion() == requirements && basis.selectionRevision() == selection
                    && basis.preceding().equals(preceding);
            preceding.add(new ChapterModels.Ref(doc.id(), adopted.version()));
            boolean linked = false;
            if (current) {
                for (var evidence : adopted.evidence()) {
                    if (!PlotPlan.matches(evidence, nodes, adopted.content())) continue;
                    links.computeIfAbsent(evidence.node(), ignored -> new ArrayList<>())
                            .add(new Link(doc.id(), doc.position(), adopted.version(), evidence.quote()));
                    linked = true;
                }
            }
            if (!linked) review.add(doc.position());
        }
        var items = nodes.stream().map(node -> new Item(node.number(), node.text(),
                List.copyOf(links.getOrDefault(node.number(), List.of())))).toList();
        return new PlotProgress(outline.version(), items, List.copyOf(review));
    }
}
