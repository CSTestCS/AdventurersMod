package com.adventurersmod.dialogue.engine;

/** Configurable scoring weights and generation budgets. */
public final class EngineConfig {
    public double wStyle = 1.0, wLength = 0.8, wNovelty = 0.7, wWeight = 0.3, wSocial = 0.8, wCoverage = 0.5;
    public double planTemperature = 0.06, constructionTemperature = 0.07, lexTemperature = 0.08;
    public double voiceBiasStrength = 0.12;
    public int maxPlansPerStrategy = 24, maxCandidatePlans = 64, generationBudget = 6, repairAttempts = 2, maxRecursion = 8;
    public long greetingCooldown = 24000; // game ticks or ms, caller-defined time unit
    public int historyWindow = 12;
    public boolean trace = false;
}
