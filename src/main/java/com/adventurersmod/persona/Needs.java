package com.adventurersmod.persona;

/** Physiological and psychological needs; 0 = satisfied, 1 = desperate (food uses player-like 0..20 points). */
public final class Needs {
    public double food = 18, saturation = 5;
    public double fatigue, loneliness, boredom, insecurity;
    public double exhaustion;
    public double hunger() { return Math.max(0, (14 - food) / 14.0); }
}
