package com.adventurersmod.dialogue.realize;

import com.adventurersmod.dialogue.knowledge.ListenerModel;
import com.adventurersmod.dialogue.semantic.Referent;
import java.util.*;

/** Running reference model during realization: what has been mentioned and what the listener can now identify. */
public final class DiscourseState {
    public final ListenerModel listener;
    private final LinkedList<Referent> mentions = new LinkedList<>();
    public final Map<String, Integer> mentionCount = new HashMap<>();
    public int sentenceIndex;
    public final Map<String, Integer> lastMentionSentence = new HashMap<>();
    /** Lexical description chosen for each referent, reused so one entity keeps one description. */
    public final Map<String, String> descriptions = new HashMap<>();

    public DiscourseState(ListenerModel base) { this.listener = base == null ? new ListenerModel() : base.copy(); }

    public void mention(Referent r, boolean nameUsed) {
        mentions.remove(r); mentions.addFirst(r);
        mentionCount.merge(r.id, 1, Integer::sum);
        lastMentionSentence.put(r.id, sentenceIndex);
        listener.knownReferents.add(r.id);
        if (nameUsed) listener.knownNames.add(r.id);
    }
    public boolean mentioned(Referent r) { return mentionCount.containsKey(r.id); }
    /** A pronoun is safe if r was mentioned within the last sentence or two and no other recent referent shares its pronoun class. */
    public boolean pronounSafe(Referent r, String pronounClass, java.util.function.Function<Referent, String> classOf) {
        Integer last = lastMentionSentence.get(r.id);
        if (last == null || sentenceIndex - last > 1) return false;
        for (Referent o : mentions) {
            if (o.equals(r)) break; // more recent than any competitor
            Integer ol = lastMentionSentence.get(o.id);
            if (ol != null && sentenceIndex - ol <= 1 && classOf.apply(o).equals(pronounClass) && !o.isSpeakerSelf()) return false;
        }
        for (Referent o : mentions) {
            if (o.equals(r)) continue;
            Integer ol = lastMentionSentence.get(o.id);
            if (ol != null && ol.equals(last) && classOf.apply(o).equals(pronounClass) && !o.isSpeakerSelf()) return false;
        }
        return true;
    }
}
