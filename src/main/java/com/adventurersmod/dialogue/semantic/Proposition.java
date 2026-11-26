package com.adventurersmod.dialogue.semantic;

import java.util.*;

/**
 * A piece of meaning independent of its wording: predicate + typed role arguments.
 * Arguments are Referents, nested Propositions, or literal values (String / Number).
 */
public final class Proposition {
    public enum Tense { PAST, PRESENT, FUTURE }
    public enum Aspect { SIMPLE, PROGRESSIVE, PERFECT }

    public final String id;
    public final String predicate;
    public final Map<String, Object> args;
    public final boolean negated;
    public final Tense tense;
    public final Aspect aspect;
    public final Epistemic epistemic; // speaker's epistemic relation; null = not a belief (e.g. a request content)
    public final boolean secret;
    public final Set<String> tags;

    private Proposition(Builder b) {
        this.id = b.id != null ? b.id : b.predicate + "#" + Integer.toHexString(Objects.hash(b.predicate, b.args.keySet(), b.argIds()));
        this.predicate = b.predicate; this.args = Collections.unmodifiableMap(new LinkedHashMap<>(b.args));
        this.negated = b.negated; this.tense = b.tense; this.aspect = b.aspect; this.epistemic = b.epistemic; this.secret = b.secret;
        this.tags = Set.copyOf(b.tags);
    }

    public static Builder of(String predicate) { return new Builder(predicate); }
    public Builder toBuilder() {
        Builder b = new Builder(predicate).id(id).negated(negated).tense(tense).aspect(aspect).epistemic(epistemic).secret(secret);
        b.args.putAll(args); b.tags.addAll(tags); return b;
    }

    public Referent ref(String role) { return args.get(role) instanceof Referent r ? r : null; }
    public Proposition prop(String role) { return args.get(role) instanceof Proposition p ? p : null; }
    public Object arg(String role) { return args.get(role); }
    public double confidence() { return epistemic == null ? 1.0 : epistemic.confidence(); }

    /** All referents mentioned (recursively). */
    public List<Referent> referents() {
        List<Referent> out = new ArrayList<>();
        for (Object o : args.values()) {
            if (o instanceof Referent r) out.add(r); else if (o instanceof Proposition p) out.addAll(p.referents());
        }
        return out;
    }

    @Override public String toString() { return (negated ? "NOT " : "") + predicate + args + "@" + tense; }

    public static final class Builder {
        private String id; private final String predicate; private final Map<String, Object> args = new LinkedHashMap<>();
        private boolean negated, secret; private Tense tense = Tense.PRESENT; private Aspect aspect = Aspect.SIMPLE; private Epistemic epistemic;
        private final Set<String> tags = new HashSet<>();
        Builder(String p) { predicate = Objects.requireNonNull(p); }
        public Builder id(String v) { id = v; return this; }
        public Builder arg(String role, Object v) { if (v != null) args.put(role, v); return this; }
        public Builder negated(boolean v) { negated = v; return this; }
        public Builder tense(Tense v) { tense = v; return this; }
        public Builder aspect(Aspect v) { aspect = v; return this; }
        public Builder epistemic(Epistemic v) { epistemic = v; return this; }
        public Builder secret(boolean v) { secret = v; return this; }
        public Builder tag(String t) { tags.add(t); return this; }
        List<String> argIds() {
            List<String> l = new ArrayList<>();
            for (Object o : args.values()) l.add(o instanceof Referent r ? r.id : o instanceof Proposition p ? p.id : String.valueOf(o));
            return l;
        }
        public Proposition build() { return new Proposition(this); }
    }
}
