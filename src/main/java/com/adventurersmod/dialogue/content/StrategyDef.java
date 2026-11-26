package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.util.*;

/**
 * A reusable discourse pattern for a goal. It is a tree of move templates with relations,
 * optionality and position flexibility; the planner expands, prunes, reorders and augments it.
 */
public final class StrategyDef {
    public static final class NodeTemplate {
        public final String move, bind, relation;  // bind: goal binding role, "@self", "@listener", or null
        public final double optional;              // 0 = required; otherwise base preference for inclusion
        public final String position;              // "after" (default), "before", "either"
        public final Guard guards;
        public final Map<String, Double> style;
        public final List<NodeTemplate> children = new ArrayList<>();
        public final int repeat;                   // max repetitions over a list binding (zero-or-more), 1 = single
        NodeTemplate(JsonObject o) {
            move = o.get("move").getAsString(); bind = Json.str(o, "bind", null); relation = Json.str(o, "rel", null);
            optional = Json.num(o, "opt", 0.0); position = Json.str(o, "pos", "after"); guards = Guard.parse(o.get("guards"));
            style = Json.numMap(o, "style"); repeat = Json.integer(o, "repeat", 1);
            if (o.has("children")) for (JsonElement c : o.getAsJsonArray("children")) children.add(new NodeTemplate(c.getAsJsonObject()));
        }
    }

    public final String id, goal, family;
    public final double weight;
    public final Guard guards;
    public final Map<String, Double> style;
    public final List<NodeTemplate> units = new ArrayList<>();
    public final boolean allowsGreeting, allowsReaction, allowsAside, allowsFarewell, allowsElaboration;

    StrategyDef(JsonObject o) {
        id = o.get("id").getAsString(); goal = o.get("goal").getAsString(); family = Json.str(o, "family", id);
        weight = Json.num(o, "weight", 1.0); guards = Guard.parse(o.get("guards")); style = Json.numMap(o, "style");
        for (JsonElement e : o.getAsJsonArray("units")) units.add(new NodeTemplate(e.getAsJsonObject()));
        JsonObject ops = o.has("operators") ? o.getAsJsonObject("operators") : new JsonObject();
        allowsGreeting = Json.bool(ops, "greeting", true); allowsReaction = Json.bool(ops, "reaction", true);
        allowsAside = Json.bool(ops, "aside", true); allowsFarewell = Json.bool(ops, "farewell", false);
        allowsElaboration = Json.bool(ops, "elaboration", true);
    }
}
