package com.adventurersmod.dialogue.realize;

import com.adventurersmod.dialogue.semantic.Epistemic;
import java.util.*;

/** Structured realization result: utterances plus everything validation and presentation need. */
public final class RealizedOutput {
    public static final class Utterance {
        public final List<String> sentences = new ArrayList<>();
        public final List<String> moveIds = new ArrayList<>();
        public final List<String> moves = new ArrayList<>();
        public String emotion = "neutral";
        public final List<String> cues = new ArrayList<>(); // delivery cues: "pause", "emphasis:<word>", "gesture:<x>"
        public String text() { return String.join(" ", sentences); }
    }
    public record Claim(String propId, Epistemic.Certainty claimed, Epistemic.Certainty actual) {}
    public record RefEvent(String refId, String mode, boolean antecedent, boolean listenerKnew) {}
    public record Component(String nodeId, String move, String constructionId, String family, List<String> lexChoices) {}

    public final List<Utterance> utterances = new ArrayList<>();
    public final Set<String> covered = new LinkedHashSet<>();
    public final List<Claim> claims = new ArrayList<>();
    public final List<RefEvent> refs = new ArrayList<>();
    public final List<Component> components = new ArrayList<>();
    public final Set<String> consumedNodes = new HashSet<>();
    public final List<String> problems = new ArrayList<>();

    public String text() { StringBuilder sb = new StringBuilder(); for (Utterance u : utterances) { if (sb.length() > 0) sb.append(' '); sb.append(u.text()); } return sb.toString(); }
    public List<String> families() { List<String> l = new ArrayList<>(); for (Component c : components) l.add(c.family()); return l; }
}
