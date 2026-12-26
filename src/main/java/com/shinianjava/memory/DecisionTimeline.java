package com.shinianjava.memory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/** In-memory history for one author-owned scope. Callers supply already confirmed changes. */
public final class DecisionTimeline {
    public record Evidence(String sourceId, int messageIndex, String text) {
        public Evidence {
            if (sourceId == null || sourceId.isBlank() || messageIndex < 0 || text == null || text.isBlank()) {
                throw new IllegalArgumentException("Evidence requires a source, message position and original text");
            }
        }
    }

    public record Change(long version, String previousValue, String value, Evidence proposal, Evidence confirmation) {
        public Change {
            if (version < 1 || value == null || value.isBlank() || Objects.equals(previousValue, value)) {
                throw new IllegalArgumentException("A change requires a positive version and a different value");
            }
            Objects.requireNonNull(confirmation, "confirmation");
        }
    }

    private final Map<String, NavigableMap<Long, Change>> histories = new HashMap<>();

    public synchronized void append(String key, Change change) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("A decision key is required");
        Objects.requireNonNull(change, "change");
        var history = histories.computeIfAbsent(key, ignored -> new TreeMap<>());
        var sameVersion = history.get(change.version());
        if (change.equals(sameVersion)) return;
        if (!history.isEmpty() && (history.lastKey() >= change.version()
                || !Objects.equals(history.lastEntry().getValue().value(), change.previousValue()))) {
            throw new IllegalArgumentException("Change does not follow the current decision");
        }
        history.put(change.version(), change);
    }

    public synchronized List<Change> recent(String key, long throughVersion, int limit) {
        if (limit < 1) throw new IllegalArgumentException("A positive result limit is required");
        var history = histories.get(key);
        return history == null ? List.of() : history.headMap(throughVersion, true)
                .descendingMap().values().stream().limit(limit).toList();
    }
}
