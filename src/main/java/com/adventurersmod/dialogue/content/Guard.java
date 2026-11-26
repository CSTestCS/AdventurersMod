package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.util.*;

/**
 * Declarative condition set: key -> condition. Keys are resolved by a {@link Resolver}
 * ("style.directness", "mood.fear", "rel.trust", "flag.greeted", "situation.night", "conf", "source", ...).
 * Conditions: ">0.5", "<=0.3", "=x", "!=x", "true", "false", or a JSON array of accepted values.
 * Unknown keys resolve to null: numeric comparisons with null fail, "false" matches null.
 */
public final class Guard {
    public interface Resolver { Object resolve(String key); }
    public static final Guard ALWAYS = new Guard(Map.of());

    private final Map<String, Object> conds;
    public Guard(Map<String, Object> conds) { this.conds = conds; }

    public static Guard parse(JsonElement e) {
        if (e == null || !e.isJsonObject()) return ALWAYS;
        Map<String, Object> m = new LinkedHashMap<>();
        for (var en : e.getAsJsonObject().entrySet()) {
            JsonElement v = en.getValue();
            if (v.isJsonArray()) { List<String> l = new ArrayList<>(); v.getAsJsonArray().forEach(x -> l.add(x.getAsString())); m.put(en.getKey(), l); }
            else m.put(en.getKey(), v.getAsString());
        }
        return new Guard(m);
    }

    public boolean isEmpty() { return conds.isEmpty(); }
    public Map<String, Object> conditions() { return conds; }

    public boolean test(Resolver r) { return firstFailure(r) == null; }

    /** Returns a human-readable reason for the first failing condition, or null if all pass (for traces). */
    public String firstFailure(Resolver r) {
        for (var e : conds.entrySet()) {
            Object actual = r.resolve(e.getKey());
            if (!matches(e.getValue(), actual)) return e.getKey() + " " + e.getValue() + " (was " + actual + ")";
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static boolean matches(Object cond, Object actual) {
        if (cond instanceof List<?> l) return actual != null && ((List<String>) l).contains(String.valueOf(actual));
        String c = String.valueOf(cond).trim();
        if (c.equals("true")) return truthy(actual);
        if (c.equals("false")) return !truthy(actual);
        String op; String rhs;
        if (c.startsWith(">=") || c.startsWith("<=") || c.startsWith("!=")) { op = c.substring(0, 2); rhs = c.substring(2).trim(); }
        else if (c.startsWith(">") || c.startsWith("<") || c.startsWith("=")) { op = c.substring(0, 1); rhs = c.substring(1).trim(); }
        else { op = "="; rhs = c; }
        Double a = num(actual), b = num(rhs);
        switch (op) {
            case ">": return a != null && b != null && a > b;
            case "<": return a != null && b != null && a < b;
            case ">=": return a != null && b != null && a >= b;
            case "<=": return a != null && b != null && a <= b;
            case "!=": return actual == null || !(b != null && a != null ? a.equals(b) : String.valueOf(actual).equals(rhs));
            default: return actual != null && (b != null && a != null ? a.equals(b) : String.valueOf(actual).equals(rhs));
        }
    }
    static boolean truthy(Object o) {
        if (o == null) return false; if (o instanceof Boolean b) return b; if (o instanceof Number n) return n.doubleValue() != 0;
        String s = o.toString(); return !s.isEmpty() && !s.equals("false") && !s.equals("0");
    }
    static Double num(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof Boolean b) return b ? 1.0 : 0.0;
        if (o == null) return null;
        try { return Double.parseDouble(o.toString()); } catch (NumberFormatException ex) { return null; }
    }
}
