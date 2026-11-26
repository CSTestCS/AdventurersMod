package com.adventurersmod.dialogue.knowledge;

import com.adventurersmod.dialogue.semantic.*;
import java.util.*;
import java.util.function.Predicate;

/**
 * What one speaker knows or believes. Separate from world truth: the game decides what enters here.
 * Each record keeps its epistemic status (source, confidence, time). A record may also be flagged as
 * a deliberately held false belief, which the validator allows the character to assert.
 */
public final class KnowledgeBase {
    public record Entry(Proposition prop, boolean worldTrue, boolean intentionalFalseBelief) {}
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public void learn(Proposition p) { learn(p, true, false); }
    public void learn(Proposition p, boolean worldTrue, boolean falseBelief) {
        Entry old = entries.get(p.id);
        if (old != null && old.prop.confidence() > p.confidence() && old.prop.epistemic != null && p.epistemic != null
            && old.prop.epistemic.source() == Epistemic.Source.FIRSTHAND) return; // don't downgrade firsthand knowledge with hearsay
        entries.put(p.id, new Entry(p, worldTrue, falseBelief));
    }
    public void forget(String id) { entries.remove(id); }
    public Optional<Entry> get(String id) { return Optional.ofNullable(entries.get(id)); }
    public boolean knows(String id) { return entries.containsKey(id); }
    public double confidence(String id) { Entry e = entries.get(id); return e == null ? 0 : e.prop.confidence(); }
    public List<Proposition> query(Predicate<Proposition> f) {
        List<Proposition> out = new ArrayList<>();
        for (Entry e : entries.values()) if (f.test(e.prop)) out.add(e.prop);
        return out;
    }
    public List<Proposition> about(String predicate) { return query(p -> p.predicate.equals(predicate)); }
    public Collection<Entry> all() { return Collections.unmodifiableCollection(entries.values()); }
    public int size() { return entries.size(); }
}
