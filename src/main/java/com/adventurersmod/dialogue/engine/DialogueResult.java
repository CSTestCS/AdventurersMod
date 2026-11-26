package com.adventurersmod.dialogue.engine;

import com.adventurersmod.dialogue.plan.DiscoursePlan;
import com.adventurersmod.dialogue.realize.RealizedOutput;
import java.util.*;

/** Text plus structured metadata for presentation, plus effects and debugging information. */
public final class DialogueResult {
    public String goalId, strategyId;
    public long seed;
    public boolean fallback;
    public DiscoursePlan plan;
    public RealizedOutput output;
    public final List<StateEffect> effects = new ArrayList<>();
    public final List<String> validationIssues = new ArrayList<>();
    public Trace trace;
    public String speakerId, listenerId;

    public String text() { return output == null ? "" : output.text(); }
    public List<RealizedOutput.Utterance> utterances() { return output == null ? List.of() : output.utterances; }
    public boolean isEmpty() { return output == null || output.utterances.isEmpty(); }
}
