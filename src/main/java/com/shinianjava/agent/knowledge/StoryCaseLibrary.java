package com.shinianjava.agent.knowledge;

import com.shinianjava.runtime.tool.ToolRunTrace;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** An immutable, local snapshot of the author's clean reference stories. */
public final class StoryCaseLibrary {
    private static final int MAX_SOURCE_BYTES = 512 * 1024;
    private static final int WINDOW = 400;
    private static final int OVERLAP = 80;
    public record Source(String id, String series, String title, String relativePath, String contentSha256, int characters) {}
    public record Rejected(String relativePath, String reason) {}
    public record Hit(Source source, int startCharacter, int endCharacter, String excerpt, List<String> matchedTextKeywords, List<String> matchedMetadataKeywords) {}
    private record Chunk(Source source, int start, int end, String text, String searchableText) {}
    private record Ranked(Chunk chunk, int score, List<String> textMatches, List<String> metadataMatches) {}
    private final List<Source> sources;
    private final List<Rejected> rejected;
    private final List<Chunk> chunks;
    private final String version;

    public StoryCaseLibrary(Path root) throws IOException {
        Path resolved = root.toRealPath();
        if (!Files.isDirectory(resolved)) throw new IOException("案例目录不可用");
        var loaded = new ArrayList<Source>();
        var skipped = new ArrayList<Rejected>();
        var indexed = new ArrayList<Chunk>();
        var seen = new HashSet<String>();
        for (Path series : children(resolved)) {
            if (!Files.isDirectory(series) || Files.isSymbolicLink(series)) continue;
            Path clean = series.resolve("清洗稿");
            if (!Files.isDirectory(clean) || Files.isSymbolicLink(clean) || !clean.toRealPath().startsWith(resolved)) continue;
            for (Path path : children(clean)) {
                String filename = path.getFileName().toString();
                if (!filename.toLowerCase(Locale.ROOT).endsWith(".txt") || !Files.isRegularFile(path)) continue;
                String relative = resolved.relativize(path).toString().replace('\\', '/');
                if (Files.isSymbolicLink(path) || !path.toRealPath().startsWith(resolved)) {
                    skipped.add(new Rejected(relative, "OUTSIDE_ROOT"));
                    continue;
                }
                String text;
                try (var stream = Files.newInputStream(path)) {
                    byte[] bytes = stream.readNBytes(MAX_SOURCE_BYTES + 1);
                    if (bytes.length > MAX_SOURCE_BYTES) { skipped.add(new Rejected(relative, "TOO_LARGE")); continue; }
                    text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                } catch (IOException e) {
                    skipped.add(new Rejected(relative, "UNREADABLE_UTF8"));
                    continue;
                }
                if (text.startsWith("\ufeff")) text = text.substring(1);
                if (text.isBlank() || text.indexOf(0) >= 0) { skipped.add(new Rejected(relative, "INVALID_TEXT")); continue; }
                String digest = ToolRunTrace.digest(text);
                if (!seen.add(digest)) { skipped.add(new Rejected(relative, "DUPLICATE_CONTENT")); continue; }
                int[] characters = text.codePoints().toArray();
                var source = new Source(ToolRunTrace.digest(relative), series.getFileName().toString(),
                        filename.substring(0, filename.length() - 4), relative, digest, characters.length);
                loaded.add(source);
                for (int start = 0; start < characters.length; start += WINDOW - OVERLAP) {
                    int end = Math.min(start + WINDOW, characters.length);
                    String excerpt = new String(characters, start, end - start);
                    indexed.add(new Chunk(source, start, end, excerpt, excerpt.toLowerCase(Locale.ROOT)));
                    if (end == characters.length) break;
                }
            }
        }
        sources = List.copyOf(loaded);
        rejected = List.copyOf(skipped);
        chunks = List.copyOf(indexed);
        version = ToolRunTrace.digest(String.join("\n", sources.stream().map(s -> s.id() + ":" + s.contentSha256()).toList()));
    }

    private static List<Path> children(Path parent) throws IOException {
        try (var entries = Files.list(parent)) { return entries.sorted().toList(); }
    }

    public List<Source> sources() { return sources; }
    public List<Rejected> rejected() { return rejected; }
    public String version() { return version; }

    /** Exact keyword baseline. Prefer content matches, then title/series matches; return one excerpt per story. */
    public List<Hit> search(List<String> keywords, String series) {
        var terms = keywords.stream().map(term -> term.strip().toLowerCase(Locale.ROOT)).distinct().toList();
        var best = new LinkedHashMap<String, Ranked>();
        for (Chunk chunk : chunks) {
            Source source = chunk.source();
            if (series != null && !series.equals(source.series())) continue;
            String metadata = (source.series() + " " + source.title()).toLowerCase(Locale.ROOT);
            var textMatches = new ArrayList<String>();
            var metadataMatches = new ArrayList<String>();
            int score = 0;
            for (String term : terms) {
                if (term.isBlank()) continue;
                boolean textMatch = chunk.searchableText().contains(term);
                boolean metadataMatch = metadata.contains(term);
                if (textMatch) { score += 100; textMatches.add(term); }
                if (metadataMatch) { score += 10; metadataMatches.add(term); }
            }
            if (score == 0) continue;
            var candidate = new Ranked(chunk, score, List.copyOf(textMatches), List.copyOf(metadataMatches));
            best.merge(source.id(), candidate, (previous, next) -> next.score() > previous.score() ? next : previous);
        }
        return best.values().stream().sorted(Comparator.comparingInt(Ranked::score).reversed())
                .limit(3).map(r -> new Hit(r.chunk().source(), r.chunk().start(), r.chunk().end(),
                        r.chunk().text(), r.textMatches(), r.metadataMatches())).toList();
    }
}
