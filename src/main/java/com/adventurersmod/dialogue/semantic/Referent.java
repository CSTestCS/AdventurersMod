package com.adventurersmod.dialogue.semantic;

import java.util.*;

/**
 * Something that can be talked about: a person, creature, place, object, group, idea.
 * Language-independent: lexical material is given as lemma keys (noun lemma) that a
 * language pack turns into words; a proper name may be supplied directly.
 */
public final class Referent {
    public enum Kind { PERSON, CREATURE, PLACE, THING, GROUP, STRUCTURE, ABSTRACT, TIME, ACTIVITY, QUANTITY }

    public final String id;
    public final Kind kind;
    public final String name;        // proper name, may be null
    public final String noun;        // lemma, e.g. "cave", "zombie", "hunter"
    public final boolean plural;
    public final String pronoun;     // "he","she","they","it" or null to derive
    public final List<String> modifiers; // adjective lemmas
    public final Integer count;      // quantity, may be null
    public final String owner;       // referent id of owner, may be null
    public final Map<String, String> attrs;

    private Referent(Builder b) {
        this.id = b.id; this.kind = b.kind; this.name = b.name; this.noun = b.noun; this.plural = b.plural;
        this.pronoun = b.pronoun; this.modifiers = List.copyOf(b.modifiers); this.count = b.count; this.owner = b.owner;
        this.attrs = Map.copyOf(b.attrs);
    }

    public static Builder of(String id, Kind kind) { return new Builder(id, kind); }
    public Builder toBuilder() {
        Builder b = new Builder(id, kind).name(name).noun(noun).plural(plural).pronoun(pronoun).count(count).owner(owner);
        b.modifiers.addAll(modifiers); b.attrs.putAll(attrs); return b;
    }

    public boolean isSpeakerSelf() { return "@speaker".equals(id) || "true".equals(attrs.get("self")); }
    public String attr(String k) { return attrs.get(k); }

    @Override public boolean equals(Object o) { return o instanceof Referent r && r.id.equals(id); }
    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return "Ref(" + id + (name != null ? "," + name : "") + (noun != null ? "," + noun : "") + ")"; }

    public static final class Builder {
        private final String id; private final Kind kind;
        private String name, noun, pronoun, owner; private boolean plural; private Integer count;
        private final List<String> modifiers = new ArrayList<>(); private final Map<String, String> attrs = new HashMap<>();
        Builder(String id, Kind kind) { this.id = Objects.requireNonNull(id); this.kind = Objects.requireNonNull(kind); }
        public Builder name(String v) { name = v; return this; }
        public Builder noun(String v) { noun = v; return this; }
        public Builder plural(boolean v) { plural = v; return this; }
        public Builder pronoun(String v) { pronoun = v; return this; }
        public Builder owner(String v) { owner = v; return this; }
        public Builder count(Integer v) { count = v; if (v != null && v != 1) plural = true; return this; }
        public Builder modifier(String v) { if (v != null && !v.isBlank()) modifiers.add(v); return this; }
        public Builder attr(String k, String v) { if (v != null) attrs.put(k, v); return this; }
        public Referent build() { return new Referent(this); }
    }
}
