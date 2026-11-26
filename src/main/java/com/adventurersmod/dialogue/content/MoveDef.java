package com.adventurersmod.dialogue.content;

import com.google.gson.JsonObject;
import java.util.*;

/** A discourse move type (extensible by content packs). */
public final class MoveDef {
    public final String id, function;
    public final boolean needsContent;         // requires a bound proposition/referent
    public final boolean assertive;            // asserting content: epistemic validation applies
    public final double minConfidence;         // required knowledge/evidence level for content
    public final boolean omittable, repeatable;
    public final Guard guards;
    public final List<String> effects;         // "greeted","disclose","propose","promise","question","commit:<k>","end"
    public final Map<String, Double> style;    // planning preference
    public final Set<String> relations;        // relations it may form with a parent (empty = any)
    public final boolean frontable;            // may be ordered before the node it relates to
    public final String fallbackText;          // lexicon key for a deliberate fallback realization

    MoveDef(JsonObject o) {
        id = o.get("id").getAsString(); function = Json.str(o, "function", "other");
        needsContent = Json.bool(o, "needsContent", false); assertive = Json.bool(o, "assertive", false);
        minConfidence = Json.num(o, "minConfidence", 0.0); omittable = Json.bool(o, "omittable", true);
        repeatable = Json.bool(o, "repeatable", false); guards = Guard.parse(o.get("guards"));
        effects = Json.strList(o, "effects"); style = Json.numMap(o, "style");
        relations = new HashSet<>(Json.strList(o, "relations")); frontable = Json.bool(o, "frontable", false);
        fallbackText = Json.str(o, "fallback", null);
    }
}
