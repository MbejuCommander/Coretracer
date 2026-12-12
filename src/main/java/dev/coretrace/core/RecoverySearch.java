package dev.coretrace.core;

import java.util.*;

/** Bounded chronological overlap buffer; page numbers are navigation hints, not record identities. */
final class RecoverySearch {
    private final NavigableMap<Integer, List<MessageData>> pages = new TreeMap<>();
    private int direction, visited, first, last, announced;
    void add(int page, int total, List<MessageData> messages) {
        pages.put(page, List.copyOf(messages));
        if (visited++ == 0) first = page;
        last = page; announced = total;
    }
    List<MessageData> messages() {
        var result = new ArrayList<MessageData>();
        pages.values().forEach(result::addAll);
        return result;
    }
    int lastBufferedPage() { return pages.lastKey(); }
    int visited() { return visited; }
    int direction() { return direction; }
    int first() { return first; }
    int last() { return last; }
    int announced() { return announced; }
    int next(String targetTimestamp, EventParser.Query query, int anchorSize) {
        if (direction == 0) {
            var data = messages();
            var events = SmartOverlap.events(data, query);
            // If this page is already older than the target, look towards newer pages.
            String oldest = events.isEmpty() ? targetTimestamp
                    : EventParser.parse(data.get(events.getLast().start()), query).timestamp();
            direction = oldest.compareTo(targetTimestamp) < 0 ? -1 : 1;
        }
        int next = last + direction;
        // Keep enough adjacent events for an anchor split across several pages.
        while (pages.size() > 1) {
            int edge = direction > 0 ? pages.firstKey() : pages.lastKey();
            int remaining = pages.entrySet().stream().filter(e -> e.getKey() != edge)
                    .mapToInt(e -> SmartOverlap.events(e.getValue(), query).size()).sum();
            if (remaining < anchorSize - 1) break;
            pages.remove(edge);
        }
        return next;
    }
}
