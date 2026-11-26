package com.adventurersmod.dialogue.context;

import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.dialogue.history.DialogueHistory;
import com.adventurersmod.dialogue.knowledge.KnowledgeBase;
import com.adventurersmod.dialogue.semantic.Referent;
import java.util.*;

/** Snapshot of the speaker for one generation request. */
public final class SpeakerState {
    public Referent self;
    public Personality personality = new Personality();
    public Mood mood = new Mood();
    public VoiceProfile voice = new VoiceProfile();
    public KnowledgeBase knowledge = new KnowledgeBase();
    public DialogueHistory history = new DialogueHistory();
    public final List<String> concerns = new ArrayList<>(); // current goal/concern keys, game-defined
    public final Map<String, Double> attributes = new HashMap<>(); // extra numeric state usable by guards (health, hunger...)
}
