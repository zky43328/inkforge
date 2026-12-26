package com.shinianjava.writing.chapter;

import com.shinianjava.writing.chapter.ChapterModels.Library;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/** Ordered, immutable selection of the adopted versions at one library revision. */
record Manuscript(List<Version> chapters) {
    static Manuscript from(Library library) {
        var adopted = new ArrayList<Version>();
        for (var document : library.chapters()) {
            if (document.acceptedVersion() == null) continue;
            var version = document.find(document.acceptedVersion());
            if (version == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "正式章节引用缺失，无法导出");
            }
            adopted.add(version);
        }
        if (adopted.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先采用至少一章正文");
        }
        return new Manuscript(List.copyOf(adopted));
    }

    String markdown() {
        var text = new StringJoiner("\n\n", "", "\n");
        for (var chapter : chapters) {
            text.add("# " + title(chapter) + "\n\n" + chapter.content());
        }
        return text.toString();
    }

    String plainText() {
        var text = new StringJoiner("\n\n", "", "\n");
        for (var chapter : chapters) {
            // Match the Markdown subset displayed by Studio, preserving ordinary punctuation and line breaks.
            var prose = chapter.content().replaceAll("(?m)^#{1,3}\\h+", "")
                    .replaceAll("\\*\\*([^*\\r\\n]+)\\*\\*|`([^`\\r\\n]+)`", "$1$2");
            text.add(title(chapter) + "\n\n" + prose);
        }
        return text.toString();
    }

    private static String title(Version chapter) {
        return chapter.title().replaceAll("[\\r\\n]+", " ").strip();
    }
}
