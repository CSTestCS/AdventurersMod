package com.adventurersmod.dialogue.content;

import com.google.gson.JsonObject;
import java.util.*;

/** A communicative goal: meaning constraints, not sentence positions. */
public final class GoalDef {
    public final String id, objective;
    public final List<String> required;    // binding roles that must be communicated
    public final List<String> optional;    // binding roles that may be communicated if relevant
    public final Set<String> allowedMoves, disallowedMoves;
    public final List<String> triggers;
    public final int priority;
    public final Guard guards;
    public final Set<String> tags;
    public final int maxChars;              // 0 = no goal-specific limit
    public final String fallback;           // lexicon key for deliberate fallback
    public final List<String> effects;      // effects applied when the goal is achieved

    GoalDef(JsonObject o) {
        id = o.get("id").getAsString(); objective = Json.str(o, "objective", "");
        required = Json.strList(o, "required"); optional = Json.strList(o, "optional");
        allowedMoves = new HashSet<>(Json.strList(o, "allowedMoves")); disallowedMoves = new HashSet<>(Json.strList(o, "disallowedMoves"));
        triggers = Json.strList(o, "triggers"); priority = Json.integer(o, "priority", 5); guards = Guard.parse(o.get("guards"));
        tags = new HashSet<>(Json.strList(o, "tags")); maxChars = Json.integer(o, "maxChars", 0); fallback = Json.str(o, "fallback", null);
        effects = Json.strList(o, "effects");
    }
    public boolean permits(String move) {
        if (disallowedMoves.contains(move)) return false;
        return allowedMoves.isEmpty() || allowedMoves.contains(move);
    }
}
