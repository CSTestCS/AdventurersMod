package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.util.*;

/**
 * A language component. Level "move" constructions realize discourse moves; "lex" entries are terminal
 * alternatives; clause/NP realization is delegated to the language pack's grammar using predicate frames.
 * Parts are recursively realized; see {@link Part}.
 */
public final class ConstructionDef {
    public static final class Part {
        public final String kind;   // text | lex | clause | np | addr | absorb | hedge | evidential | break | name | marker
        public final String value;  // text, lexicon key, role path, relation...
        public final JsonObject opts;
        public final double optional; // 0 = required
        public final Map<String, Double> optStyle; // style that favours including an optional part
        Part(JsonObject o) {
            String k = null, v = null;
            for (String cand : List.of("text", "lex", "clause", "np", "addr", "absorb", "hedge", "evidential", "break", "name", "marker")) {
                if (o.has(cand)) { k = cand; v = o.get(cand).isJsonPrimitive() ? o.get(cand).getAsString() : ""; break; }
            }
            if (k == null) throw new JsonParseException("Construction part has no kind: " + o);
            kind = k; value = v; opts = o; optional = Json.num(o, "opt", 0.0); optStyle = Json.numMap(o, "optStyle");
        }
        public String opt(String key, String def) { return Json.str(opts, key, def); }
    }

    public final String id, locale, level, accepts, family;
    public final Guard guards;
    public final Map<String, Double> style;
    public final double weight;
    public final List<Part> parts = new ArrayList<>();
    public final Set<String> requires;     // "rel:cause" etc. required child relations / bindings
    public final String claims;            // certainty claimed when unmarked: "auto" (from parts) or SURE/LIKELY/...
    public final String mood;              // overall sentence mood: decl|question|exclaim|imperative
    public final Set<String> tags;
    public final int cost;
    public final boolean coversContent; // authored text that itself expresses the node's content

    ConstructionDef(JsonObject o) {
        id = o.get("id").getAsString(); locale = Json.str(o, "locale", "en_us"); level = Json.str(o, "level", "move");
        accepts = o.get("accepts").getAsString(); family = Json.str(o, "family", id); guards = Guard.parse(o.get("guards"));
        style = Json.numMap(o, "style"); weight = Json.num(o, "weight", 1.0); requires = new HashSet<>(Json.strList(o, "requires"));
        claims = Json.str(o, "claims", "auto"); mood = Json.str(o, "mood", "decl"); tags = new HashSet<>(Json.strList(o, "tags"));
        cost = Json.integer(o, "cost", 1);
        coversContent = Json.bool(o, "covers", false);
        for (JsonElement e : o.getAsJsonArray("parts")) parts.add(new Part(e.getAsJsonObject()));
    }
}
