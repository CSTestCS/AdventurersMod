package com.adventurersmod.dialogue.context;

import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/**
 * Everything one generation needs. It is treated as an immutable snapshot for the duration of the
 * generation (callers must not mutate the referenced states while the engine runs).
 */
public final class DialogueRequest {
    public String trigger;                 // e.g. "player_approach", "world_event", "response"
    public String goalId;                  // optional explicit goal; otherwise resolved from trigger
    public SpeakerState speaker;
    public ListenerState listener;         // may be null
    public final Map<String, Object> bindings = new LinkedHashMap<>(); // goal role -> Proposition/Referent/value
    public final List<Proposition> relevantFacts = new ArrayList<>();  // optional supporting propositions (speaker must know them)
    public final Set<String> situation = new HashSet<>();            // situational tags: "night","raining","in_danger","private","group"
    public final Map<String, Double> situationValues = new HashMap<>(); // numeric situation values: "urgency", "time_of_day"
    public String respondingTo;            // id of the act being responded to, if any
    public OutputConstraints constraints = new OutputConstraints();
    public long now;

    public double urgency() { return situationValues.getOrDefault("urgency", 0.0); }
    public String listenerId() { return listener != null && listener.self != null ? listener.self.id : "@none"; }
}
