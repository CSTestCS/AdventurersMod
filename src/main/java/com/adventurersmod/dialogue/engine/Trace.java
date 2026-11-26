package com.adventurersmod.dialogue.engine;

import java.util.*;

/** Explainability trace: why plans and components were selected or rejected. Not shown to players. */
public final class Trace {
    private final List<String> lines = new ArrayList<>();
    private final boolean enabled;
    public Trace(boolean enabled) { this.enabled = enabled; }
    public void add(String s) { if (enabled) lines.add(s); }
    public void add(String fmt, Object... args) { if (enabled) lines.add(String.format(fmt, args)); }
    public List<String> lines() { return lines; }
    public boolean enabled() { return enabled; }
    @Override public String toString() { return String.join("\n", lines); }
}
