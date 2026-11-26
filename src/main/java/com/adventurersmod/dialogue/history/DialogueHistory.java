package com.adventurersmod.dialogue.history;

import java.util.*;

/**
 * Speaker-side record of past dialogue: strategies, construction families, move signatures, exact
 * utterances, topics, and conversational commitments. Used for novelty scoring and continuity.
 */
public final class DialogueHistory {
    public record Record(long time, String listenerId, String goalId, String strategyId, String moveSignature,
                         List<String> constructionFamilies, List<String> texts, Set<String> propositions) {}

    private final Deque<Record> records = new ArrayDeque<>();
    private final int capacity;
    /** Commitments / open points, keyed "promise:...", "proposal:...", "question:..." -> listener id. */
    public final Map<String, String> openCommitments = new LinkedHashMap<>();
    /** listenerId -> last time greeted */
    public final Map<String, Long> lastGreeted = new HashMap<>();
    /** listenerId -> set of proposition ids already told to them */
    public final Map<String, Set<String>> told = new HashMap<>();
    /** Topics a listener rejected or asked to avoid. */
    public final Map<String, Set<String>> avoidedTopics = new HashMap<>();

    public DialogueHistory(int capacity) { this.capacity = capacity; }
    public DialogueHistory() { this(64); }

    public void add(Record r) {
        records.addFirst(r);
        while (records.size() > capacity) records.removeLast();
        told.computeIfAbsent(r.listenerId(), k -> new HashSet<>()).addAll(r.propositions());
    }
    public List<Record> recent(int n) {
        List<Record> out = new ArrayList<>(); Iterator<Record> it = records.iterator();
        while (it.hasNext() && out.size() < n) out.add(it.next());
        return out;
    }
    /** Decaying usage count of a key in recent history (more recent = heavier). */
    public double recency(java.util.function.Function<Record, Collection<String>> extractor, String key, int window) {
        double s = 0; int i = 0;
        for (Record r : records) {
            if (i >= window) break;
            if (extractor.apply(r).contains(key)) s += 1.0 / (1 + i * 0.5);
            i++;
        }
        return s;
    }
    public boolean toldTo(String listener, String propId) { return told.getOrDefault(listener, Set.of()).contains(propId); }
    public boolean saidRecently(String text, int window) {
        int i = 0; for (Record r : records) { if (i++ >= window) break; if (r.texts().contains(text)) return true; } return false;
    }
    public Collection<Record> all() { return Collections.unmodifiableCollection(records); }
}
