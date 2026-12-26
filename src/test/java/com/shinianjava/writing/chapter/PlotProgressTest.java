package com.shinianjava.writing.chapter;

import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlotProgressTest {
    private final OutlineVersion outline = new OutlineVersion("work", 1,
            "人物介绍\n- 情节：邮递员收到信\n- 情节：站台重逢", OutlineVersionStatus.ACCEPTED, 0);

    @Test void readsExplicitNodesBeforeOldChapterHeadings() {
        assertEquals(List.of("邮递员收到信", "站台重逢"), PlotPlan.read(outline.content()).stream()
                .map(PlotPlan.Node::text).toList());
        assertEquals(2, PlotPlan.read("第一章收到信。第二章在站台重逢。").size());
        assertTrue(PlotPlan.read("只写了背景介绍").isEmpty());
    }

    @Test void changingAnAdoptedPredecessorInvalidatesLaterLinksWithoutChangingTheManuscript() {
        var first = new Version("work", "a", 2, "来信", "他翻开信封。", "REVISE", 1, null, "chat", 0,
                new Basis(1, 0, 1, List.of()), null, List.of(new PlotPlan.Evidence(1,"他翻开信封")));
        var second = new Version("work", "b", 1, "站台", "她站在站台。", "GENERATE", null, null, "chat", 1,
                new Basis(1, 0, 1, List.of(new Ref("a", 1))), null, List.of(new PlotPlan.Evidence(2,"她站在站台")));
        var library = new Library(6, List.of(new Document("work", "a", 1, 2, null, List.of(first)),
                new Document("work", "b", 2, 1, null, List.of(second))));
        var progress = PlotProgress.from(outline, library, 0, 1);
        assertEquals(1, progress.items().get(0).links().size());
        assertTrue(progress.items().get(1).links().isEmpty());
        assertEquals(List.of(2), progress.needsReview());
        assertEquals(2, Manuscript.from(library).chapters().size());
        var revised = new OutlineVersion("work", 2, outline.content(), OutlineVersionStatus.ACCEPTED, 0);
        assertEquals(List.of(1,2), PlotProgress.from(revised, library, 0, 1).needsReview());
        assertTrue(PlotProgress.from(revised, library, 0, 1).items().stream().allMatch(i -> i.links().isEmpty()));
    }
}
