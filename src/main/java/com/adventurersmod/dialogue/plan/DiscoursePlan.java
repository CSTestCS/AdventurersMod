package com.adventurersmod.dialogue.plan;

import java.util.*;

/** A structured plan: ordered top-level discourse units, each a tree of related moves. */
public final class DiscoursePlan {
    public final String strategyId, family;
    public final List<PlanNode> units = new ArrayList<>();
    public double score;
    public final Map<String, Double> scoreParts = new LinkedHashMap<>();
    public final List<String> notes = new ArrayList<>();

    public DiscoursePlan(String strategyId, String family) { this.strategyId = strategyId; this.family = family; }

    public DiscoursePlan copy() {
        DiscoursePlan p = new DiscoursePlan(strategyId, family);
        for (PlanNode u : units) p.units.add(u.copy());
        p.notes.addAll(notes); return p;
    }

    /** Delivery order: for each node, its 'before' children, the node, then its 'after' children. */
    public List<PlanNode> linearize() {
        List<PlanNode> out = new ArrayList<>();
        for (PlanNode u : units) lin(u, out);
        return out;
    }
    private static void lin(PlanNode n, List<PlanNode> out) {
        for (PlanNode c : n.children) if ("before".equals(c.position)) lin(c, out);
        out.add(n);
        for (PlanNode c : n.children) if (!"before".equals(c.position)) lin(c, out);
    }
    public List<PlanNode> all() { List<PlanNode> l = new ArrayList<>(); for (PlanNode u : units) collect(u, l); return l; }
    private static void collect(PlanNode n, List<PlanNode> l) { l.add(n); for (PlanNode c : n.children) collect(c, l); }

    /** Structural signature (move order with relations) used for repetition control and structural comparison. */
    public String signature() {
        StringBuilder sb = new StringBuilder();
        for (PlanNode n : linearize()) { if (sb.length() > 0) sb.append('>'); sb.append(n.move); if (n.relation != null) sb.append(':').append(n.relation); }
        return sb.toString();
    }
    public String describe() {
        StringBuilder sb = new StringBuilder(strategyId).append(String.format(" score=%.3f ", score)).append(scoreParts).append('\n');
        for (PlanNode u : units) describe(u, 1, sb);
        return sb.toString();
    }
    private static void describe(PlanNode n, int d, StringBuilder sb) {
        sb.append("  ".repeat(d)).append(n.position.equals("before") && n.parent != null ? "<" : "").append(n).append(n.required ? " *" : "")
            .append(n.origin.equals("strategy") ? "" : " {" + n.origin + "}").append('\n');
        for (PlanNode c : n.children) describe(c, d + 1, sb);
    }
}
