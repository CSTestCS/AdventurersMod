package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.util.*;

/** Terminal lexical alternative. Text may contain recursive tokens: {lex:key} {np:role} {addr} {name:self}. */
public final class LexEntry {
    public final String text;
    public final Map<String, Double> style;
    public final Guard guards;
    public final Set<String> tags;
    public final double weight;
    public final String claims; // certainty claimed by this item (for hedges/evidentials), or null

    LexEntry(JsonElement e) {
        if (e.isJsonPrimitive()) { text = e.getAsString(); style = Map.of(); guards = Guard.ALWAYS; tags = Set.of(); weight = 1; claims = null; return; }
        JsonObject o = e.getAsJsonObject();
        text = o.get("t").getAsString(); style = Json.numMap(o, "style"); guards = Guard.parse(o.get("guards"));
        tags = new HashSet<>(Json.strList(o, "tags")); weight = Json.num(o, "w", 1.0); claims = Json.str(o, "claims", null);
    }
}
