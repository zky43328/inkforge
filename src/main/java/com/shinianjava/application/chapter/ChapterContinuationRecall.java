package com.shinianjava.application.chapter;

import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.ChapterSourceRange;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Bounded literal lookup. Matches are hints; excerpts are verified adopted prose. */
final class ChapterContinuationRecall {
    private static final int MAX_EXCERPTS = 4;
    private static final int MAX_TERMS = 64;
    private static final Pattern DECLARATION = Pattern.compile(
            "(?:人名|角色|人物|物件|道具|别名)\\h*(?:[：:]\\h*|(?=[「『“]))[「『“]?([\\p{L}\\p{N}·_-]{1,32})(?![\\p{L}\\p{N}·_-])");
    private static final Pattern ALIAS_PAIR = Pattern.compile(
            "(?:人名|角色|人物|物件|道具)\\h*[：:]\\h*([\\p{L}\\p{N}·_-]{1,32})\\h*[（(]\\h*别名\\h*[：:]\\h*([\\p{L}\\p{N}·_-]{1,32})\\h*[）)]");
    private static final Pattern HEADING = Pattern.compile(
            "(?m)^\\h*(?:#{1,6}\\h*|[-*]\\h+)?第\\h*([0-9]{1,4}|[一二三四五六七八九十两]{1,3})\\h*章");

    private static final Pattern REPORTED = Pattern.compile("(?:只?听|据)[\\p{L}\\p{N}·]{1,16}?(?:转述|说|讲)");
    private static final Pattern UNVERIFIED = Pattern.compile(
            "(?:尚未|未经|还未|还没|未)(?:核实|证实|确认)|没(?:有)?见过军报|没有第二(?:个|条)?(?:消息)?来源");
    private static final String SENTENCE_ENDS = "。！？；\r\n";

    private ChapterContinuationRecall() {}

    record Excerpt(SourceRange source, String content) {}
    record Result(List<RecallMatch> matches, List<Excerpt> excerpts, boolean incomplete) {}
    private record Span(int start, int end) {}

    static ChapterDigest digest(ChapterModel.Input input, Version source) {
        var history = input.chapterHistory();
        if (history == null || history.chapterRevision() != input.library().revision() || !history.workId().equals(source.workId())) return null;
        var digest = history.find(source.chapterId(), source.version());
        return digest != null && !digest.items().isEmpty() && digest.matches(source) ? digest : null;
    }

    static Result locate(ChapterModel.Input input, List<Version> preceding, int position, String author) {
        var earlier = preceding.subList(0, preceding.size() - 1);
        var digests = earlier.stream().map(source -> digest(input, source)).toList();
        String outline = input.context() == null ? "" : input.context().outline().content();
        String scene = author + "\n" + chapterSection(outline, position) + "\n" + preceding.get(preceding.size() - 1).content();
        var names = new LinkedHashSet<String>();
        declaredNames(author, names);
        declaredNames(outline, names);
        if (input.context() != null) {
            for (var requirement : input.context().requirements().requirements())
                declaredNames(requirement.key() + ":" + requirement.value(), names);
        }
        names.removeIf(name -> !containsName(scene, name));
        addAliases(author, scene, names);
        addAliases(outline, scene, names);
        for (var digest : digests) {
            if (digest == null || digest.story() == null) continue;
            for (var character : digest.story().characters()) {
                if (!containsName(scene, character.name())
                        && character.aliases().stream().noneMatch(alias -> containsName(scene, alias))) continue;
                names.add(character.name());
                names.addAll(character.aliases());
            }
        }
        var terms = names.stream().limit(MAX_TERMS).toList();
        var matches = new ArrayList<RecallMatch>();
        var excerpts = new ArrayList<Excerpt>();
        boolean incomplete = false;
        for (int index = 0; index < earlier.size(); index++) {
            var source = earlier.get(index);
            var chapter = input.library().find(source.chapterId());
            if (!ChapterSourceRange.adopted(chapter, source) || !source.equals(chapter.find(chapter.acceptedVersion()))) continue;
            var ref = new Ref(source.chapterId(), source.version());
            var note = input.chapterNotes().get(ref);
            var digest = digests.get(index);
            var modes = new ArrayList<String>();
            var spans = new LinkedHashSet<Span>();
            if (note != null && note.matches(source) && hasTerm(note.note(), terms)) {
                modes.add("NOTE");
                note.evidence().forEach(e -> spans.add(new Span(e.start(), e.end())));
            }
            if (digest != null) {
                var items = digest.items().stream().filter(item -> hasTerm(item.text(), terms)
                        || item.evidence().stream().anyMatch(e -> hasTerm(e.quote(), terms))).toList();
                if (!items.isEmpty()) {
                    modes.add("SUMMARY");
                    items.forEach(item -> item.evidence().forEach(e -> spans.add(new Span(e.start(), e.end()))));
                }
            }
            if (modes.isEmpty()) continue;
            matches.add(new RecallMatch(ref, modes));
            for (var span : spans.stream().sorted(Comparator.comparingInt(Span::start).thenComparingInt(Span::end)).toList()) {
                if (excerpts.size() >= MAX_EXCERPTS) {
                    incomplete = true;
                    break;
                }
                var excerpt = read(source, span);
                if (excerpt == null) incomplete = true;
                else excerpts.add(excerpt);
            }
        }
        return new Result(List.copyOf(matches), List.copyOf(excerpts), incomplete);
    }

    /** Quotes wording cues from excerpts already selected for this request. */
    static String wordingGuidance(List<Excerpt> excerpts) {
        var reported = new LinkedHashSet<String>();
        var unverified = new LinkedHashSet<String>();
        for (var excerpt : excerpts) {
            collectCues(excerpt.content(), REPORTED, SENTENCE_ENDS, reported);
            collectCues(excerpt.content(), UNVERIFIED, SENTENCE_ENDS + "，、”」』", unverified);
        }
        if (reported.isEmpty() && unverified.isEmpty()) return "";
        var hint = new StringBuilder("续写证据提示（引文是已经提供的采用版原文中的措辞线索）：\n");
        if (!reported.isEmpty()) hint.append("- 消息来源：").append(quoteCues(reported)).append('\n');
        if (!unverified.isEmpty()) hint.append("- 未经证实线索：").append(quoteCues(unverified)).append('\n');
        hint.append("- 写作参考：可以保留悬念，也可以让角色根据手头消息行动。消息来源是否在本场交代，由叙事视角、节奏和作者要求决定。")
                .append("传闻可在新场景中经人物发现、偶遇或新线索自然揭晓；如果本场没有揭晓，措辞要区分角色判断和已经发生的事实。")
                .append("引文是定位线索，具体说话人和知情范围以场景上下文为准。");
        return hint.toString();
    }

    private static void collectCues(String text, Pattern markers, String delimiters, LinkedHashSet<String> cues) {
        var matches = markers.matcher(text);
        while (cues.size() < 2 && matches.find()) {
            int start = matches.start();
            while (start > 0 && delimiters.indexOf(text.charAt(start - 1)) < 0 && matches.end() - start < 96) start--;
            if (start > 0 && delimiters.indexOf(text.charAt(start - 1)) < 0) continue;
            cues.add(text.substring(start, matches.end()).strip());
        }
    }

    private static String quoteCues(LinkedHashSet<String> cues) {
        return String.join("；", cues.stream().map(cue -> "「" + cue + "」").toList());
    }

    private static Excerpt read(Version source, Span span) {
        if (span.start() < 0 || span.end() <= span.start() || span.end() > source.content().length()) return null;
        try {
            var range = ChapterSourceRange.read(source, span.start(), span.end() - span.start());
            if (range.end() != span.end()) return null;
            return new Excerpt(new SourceRange(new Ref(source.chapterId(), source.version()), ChapterDigest.hash(source),
                    range.start(), range.end()), range.content());
        } catch (IllegalArgumentException invalidRange) {
            return null;
        }
    }

    private static void declaredNames(String text, LinkedHashSet<String> names) {
        var matcher = DECLARATION.matcher(text);
        while (matcher.find()) names.add(matcher.group(1));
    }

    private static void addAliases(String text, String scene, LinkedHashSet<String> names) {
        var matcher = ALIAS_PAIR.matcher(text);
        while (matcher.find()) {
            if (containsName(scene, matcher.group(1)) || containsName(scene, matcher.group(2))) {
                names.add(matcher.group(1));
                names.add(matcher.group(2));
            }
        }
    }

    private static boolean hasTerm(String text, List<String> terms) {
        return terms.stream().anyMatch(name -> containsName(text, name));
    }

    private static boolean containsName(String text, String name) {
        if (name.isBlank()) return false;
        // Latin names need word boundaries; Han names commonly appear without spaces.
        if (name.codePoints().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN))
            return text.contains(name);
        return Pattern.compile("(?<![a-zA-Z0-9_])" + Pattern.quote(name) + "(?![a-zA-Z0-9_])").matcher(text).find();
    }

    private static String chapterSection(String outline, int position) {
        var headings = HEADING.matcher(outline);
        while (headings.find()) {
            if (chapterNumber(headings.group(1)) == position) {
                int start = headings.end();
                return outline.substring(start, headings.find() ? headings.start() : outline.length());
            }
        }
        return "";
    }

    private static int chapterNumber(String number) {
        if (number.charAt(0) <= '9') return Integer.parseInt(number);
        String digits = "零一二三四五六七八九";
        String normalized = number.replace('两', '二');
        int ten = normalized.indexOf('十');
        if (ten < 0) return normalized.length() == 1 ? digits.indexOf(normalized.charAt(0)) : -1;
        if (ten > 1 || normalized.length() > ten + 2) return -1;
        return (ten == 0 ? 1 : digits.indexOf(normalized.charAt(0))) * 10
                + (ten + 1 == normalized.length() ? 0 : digits.indexOf(normalized.charAt(ten + 1)));
    }
}
