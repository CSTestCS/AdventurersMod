package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.util.*;

/**
 * Language-specific argument frame for a predicate: which role is subject, the verb lemma (or lexicon
 * key), object/complement roles, prepositional complements, adjective predicate, infinitival complement.
 */
public final class PredicateFrame {
    public record Comp(List<String> preps, String role, boolean optional) {}
    public final String subj, verb, obj, iobj, xcomp, exist, particle;
    public final List<String> adj;           // adjective alternatives (or lex:key)
    public final List<Comp> comps = new ArrayList<>();
    public final Map<String, String> types;  // role -> "ref" | "prop" | "value"
    public final Map<String, Double> style;
    public final Guard guards;
    public final String id;
    public final String nounForm;
    public final String aspect;              // default aspect for this frame (e.g. progressive), or null            // for nominalization: "the attack on {patient}" (unused in en clause)

    PredicateFrame(String pred, int idx, JsonObject o) {
        id = pred + "/" + idx;
        subj = Json.str(o, "subj", null); verb = Json.str(o, "verb", null); obj = Json.str(o, "obj", null); iobj = Json.str(o, "iobj", null);
        xcomp = Json.str(o, "xcomp", null); exist = Json.str(o, "exist", null); particle = Json.str(o, "particle", null);
        adj = Json.strList(o, "adj"); style = Json.numMap(o, "style"); guards = Guard.parse(o.get("guards")); nounForm = Json.str(o, "noun", null); aspect = Json.str(o, "aspect", null);
        types = new HashMap<>();
        if (o.has("types")) for (var e : o.getAsJsonObject("types").entrySet()) types.put(e.getKey(), e.getValue().getAsString());
        if (o.has("comp")) for (JsonElement c : o.getAsJsonArray("comp")) {
            JsonObject co = c.getAsJsonObject();
            comps.add(new Comp(Arrays.asList(co.get("prep").getAsString().split("\\|")), co.get("role").getAsString(), Json.bool(co, "opt", true)));
        }
    }
    /** Roles this frame needs to be present to be eligible. */
    public List<String> requiredRoles() {
        List<String> r = new ArrayList<>();
        if (subj != null && !subj.startsWith("@")) r.add(subj); if (obj != null) r.add(obj); if (iobj != null) r.add(iobj);
        if (xcomp != null) r.add(xcomp); if (exist != null) r.add(exist);
        for (Comp c : comps) if (!c.optional) r.add(c.role);
        return r;
    }
}
