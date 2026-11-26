package com.adventurersmod.dialogue.knowledge;

import java.util.*;

/** What the speaker believes the listener knows: propositions, referent identities, names. */
public final class ListenerModel {
    public final Set<String> knownPropositions = new HashSet<>();
    public final Set<String> knownReferents = new HashSet<>(); // listener can identify the referent ("the mine")
    public final Set<String> knownNames = new HashSet<>();     // listener knows the referent by name
    public boolean knowsProp(String id) { return knownPropositions.contains(id); }
    public boolean knowsRef(String id) { return knownReferents.contains(id) || knownNames.contains(id); }
    public boolean knowsName(String id) { return knownNames.contains(id); }
    public ListenerModel copy() {
        ListenerModel m = new ListenerModel(); m.knownPropositions.addAll(knownPropositions); m.knownReferents.addAll(knownReferents);
        m.knownNames.addAll(knownNames); return m;
    }
}
