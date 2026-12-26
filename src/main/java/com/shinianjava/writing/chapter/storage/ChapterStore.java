package com.shinianjava.writing.chapter.storage;

import com.shinianjava.writing.chapter.ChapterModels.Basis;
import com.shinianjava.writing.chapter.PlotPlan;
import java.util.List;
import com.shinianjava.writing.chapter.ChapterModels.Library;
import com.shinianjava.writing.chapter.ChapterModels.ModelInfo;
import com.shinianjava.writing.chapter.ChapterModels.Version;

public interface ChapterStore {
    Library read(String work);

    void requireRevision(String work, long expected);

    default Version append(String work, Library expected, String chapter, String conversation, int source,
                           String kind, String title, String content, Basis basis, ModelInfo model, Integer restoredFrom) {
        return append(work, expected, chapter, conversation, source, kind, title, content, basis, model, restoredFrom, List.of());
    }

    Version append(String work, Library expected, String chapter, String conversation, int source,
                   String kind, String title, String content, Basis basis, ModelInfo model, Integer restoredFrom,
                   List<PlotPlan.Evidence> evidence);

    Version adopt(String work, Library expected, String chapter, int version);
}
