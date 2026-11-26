package com.adventurersmod.dialogue.context;

import com.adventurersmod.dialogue.character.Relationship;
import com.adventurersmod.dialogue.knowledge.ListenerModel;
import com.adventurersmod.dialogue.semantic.Referent;

/** The addressee as seen by the speaker. Listener may be null for monologue/ambient barks. */
public final class ListenerState {
    public Referent self;
    public Relationship relationship = new Relationship();
    public ListenerModel model = new ListenerModel();
    /** Number of other participants/onlookers; affects privacy and framing. */
    public int audience;
    public boolean isPlayer;
}
