package com.adventurersmod.dialogue.plan;

import java.util.*;

/** One discourse move in a plan tree, with semantic content and its rhetorical relation to its parent. */
public final class PlanNode {
    public final String id;
    public final String move;
    public Object content;          // Proposition | Referent | String | List | null
    public String bindRole;         // goal role it carries (for coverage), may be null
    public String relation;         // relation to parent: elaboration, evidence, cause, consequence, contrast, concession, response, ...
    public String position = "after"; // "before" or "after" its parent
    public boolean required;
    public String origin = "strategy"; // "strategy" or operator name
    public boolean reminder;        // content already known to listener; repeated deliberately
    public Map<String, Double> style = Map.of();
    public final List<PlanNode> children = new ArrayList<>();
    public PlanNode parent;

    public PlanNode(String id, String move) { this.id = id; this.move = move; }

    public PlanNode copy() {
        PlanNode n = new PlanNode(id, move);
        n.content = content; n.bindRole = bindRole; n.relation = relation; n.position = position; n.required = required;
        n.origin = origin; n.reminder = reminder; n.style = style;
        for (PlanNode c : children) { PlanNode cc = c.copy(); cc.parent = n; n.children.add(cc); }
        return n;
    }
    public void add(PlanNode c) { c.parent = this; children.add(c); }
    public boolean hasChild(String relation) { for (PlanNode c : children) if (relation.equals(c.relation)) return true; return false; }
    @Override public String toString() { return move + (relation != null ? "[" + relation + "]" : "") + (content != null ? "(" + content + ")" : ""); }
}
