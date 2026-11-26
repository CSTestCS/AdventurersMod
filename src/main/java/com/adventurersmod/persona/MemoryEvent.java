package com.adventurersmod.persona;

import java.util.*;

/** Something that happened to or around the adventurer. Feeds mood, opinions, knowledge and dialogue. */
public final class MemoryEvent {
    public long time;
    public String type;          // attacked_by, saw_death, gifted, helped, traded, robbed, explored, found_loot, built, met, defeated, fled, learned, promised, task_done
    public String subject;       // uuid or thing key
    public String subjectName;
    public String other;         // secondary subject
    public String place;         // place key
    public double weight;        // emotional significance 0..1
    public double valence;       // -1..1
    public Set<String> withIds = new HashSet<>(); // others present (shared memories)
    public MemoryEvent() {}
    public MemoryEvent(long time, String type, String subject, String subjectName, double weight, double valence) {
        this.time = time; this.type = type; this.subject = subject; this.subjectName = subjectName; this.weight = weight; this.valence = valence;
    }
}
