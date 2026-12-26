package com.shinianjava.writing.chapter;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Node numbers are local to an immutable outline version. Never match by number across revisions. */
public final class PlotPlan {
    private static final Pattern NODE = Pattern.compile("^\\h*(?:[-*+]\\h+)?情节[：:]\\h*(.+?)\\h*$");
    private static final Pattern CHAPTER = Pattern.compile("(?:^|[。！？\\n])\\h*(?:#{1,6}\\h*)?第[一二三四五六七八九十百零两0-9]+章([^。！？\\n]*)");

    private PlotPlan() {}

    public record Node(int number, String text) {}
    public record Evidence(int node, String quote) {}

    public static List<Node> read(String outline) {
        var nodes = new ArrayList<Node>();
        for (String line : outline.split("\\R")) {
            var match = NODE.matcher(line);
            if (match.matches() && !match.group(1).isBlank()) {
                nodes.add(new Node(nodes.size() + 1, match.group(1).strip()));
            }
        }
        if (!nodes.isEmpty()) return List.copyOf(nodes);
        // Older outlines often have only chapter descriptions. Keep their granularity.
        var chapters = CHAPTER.matcher(outline);
        while (chapters.find()) {
            String text = chapters.group(1).replaceFirst("^[\\h：:、，,.-]+", "").strip();
            if (!text.isEmpty()) nodes.add(new Node(nodes.size() + 1, text));
        }
        return List.copyOf(nodes);
    }

    public static boolean matches(Evidence evidence, List<Node> nodes, String content) {
        return evidence.node() > 0 && evidence.node() <= nodes.size() && evidence.quote() != null
                && evidence.quote().strip().length() >= 4 && evidence.quote().length() <= 120
                && content.contains(evidence.quote());
    }
}
