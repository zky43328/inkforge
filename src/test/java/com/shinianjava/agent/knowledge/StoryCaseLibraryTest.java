package com.shinianjava.agent.knowledge;

import com.shinianjava.agent.tool.cases.SearchStoryCasesTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class StoryCaseLibraryTest {
    @TempDir Path root;
    Path write(String path, String text) throws Exception {
        Path target = root.resolve(path);
        Files.createDirectories(target.getParent());
        return Files.writeString(target, text);
    }

    @Test void onlyCleanStoriesAreIndexedAndExactDuplicatesAndInvalidTextsAreReported() throws Exception {
        write("A/清洗稿/alpha.txt", "一封信引出谜题");
        write("B/清洗稿/duplicate.txt", "一封信引出谜题");
        write("B/清洗稿/empty.txt", " ");
        write("A/raw.txt", "原稿不应被检索");
        write("C/other/beta.txt", "非清洗稿");
        write("A/清洗稿/ignored.md", "不是TXT");
        var library = new StoryCaseLibrary(root);
        assertEquals(1,library.sources().size());
        assertEquals(List.of("DUPLICATE_CONTENT", "INVALID_TEXT"),library.rejected().stream().map(StoryCaseLibrary.Rejected::reason).toList());
        assertEquals("A/清洗稿/alpha.txt",library.sources().get(0).relativePath());
        assertTrue(library.search(List.of("原稿"),null).isEmpty());
    }

    @Test void indexedExcerptUsesReproducibleCharacterOffsetsAndSnapshotVersion() throws Exception {
        String text = "日常".repeat(230) + "📖藏在旧信里的谜题" + "回家".repeat(260);
        Path path = write("悬疑/清洗稿/灯塔.txt",text);
        write("其他/清洗稿/谜题.txt","没有线索，只有书名。");
        var first = new StoryCaseLibrary(root);
        var hits = first.search(List.of("旧信","谜题"),null);
        assertEquals(2,hits.size());
        var best = hits.get(0);
        assertEquals("灯塔",best.source().title());
        int[] chars = text.codePoints().toArray();
        assertEquals(new String(chars,best.startCharacter(),best.endCharacter()-best.startCharacter()),best.excerpt());
        assertEquals(List.of("旧信","谜题"),best.matchedTextKeywords());
        assertTrue(best.endCharacter()-best.startCharacter()<=400);
        assertEquals(first.version(),new StoryCaseLibrary(root).version());
        Files.writeString(path,"新的正文");
        assertNotEquals(first.version(),new StoryCaseLibrary(root).version());
        assertEquals(best,first.search(List.of("旧信","谜题"),null).get(0));
    }

    @Test void toolReturnsBoundedDistinctStoriesAndRejectsArbitraryPaths() throws Exception {
        for(int i=0;i<5;i++) write("悬疑/清洗稿/案"+i+".txt","灯塔信件线索"+i);
        write("奇幻/清洗稿/奇幻.txt","灯塔信件线索奇幻");
        var tool=new SearchStoryCasesTool(new StoryCaseLibrary(root));
        var result=tool.execute("{\"keywords\":[\"灯塔\"],\"series\":\"悬疑\"}");
        assertEquals("OK",result.status());
        var hits=new JsonMapper().readTree(result.content()).path("hits");
        assertEquals(3,hits.size());
        for(var hit:hits) assertEquals("悬疑",hit.path("source").path("series").asString());
        assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute("{\"keywords\":[\"灯塔\"],\"path\":\"../raw.txt\"}").status());
        assertEquals("INVALID_TOOL_ARGUMENTS",tool.execute("{\"keywords\":[\"灯塔\"],\"keywords\":[\"信件\"]}").status());
        assertEquals("NOT_FOUND",tool.execute("{\"keywords\":[\"不存在的术语\"]}").status());
        assertEquals("NOT_FOUND",tool.execute("{\"keywords\":[\"灯塔\"],\"series\":\"../\"}").status());
    }
}
