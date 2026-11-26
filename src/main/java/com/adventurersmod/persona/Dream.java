package com.adventurersmod.persona;

/**
 * A long-term aspiration. type: build | acquire | explore | wealth | master | befriend | avenge | settle | protect.
 * target: structure template id, item id, structure id, skill name, entity uuid ... depending on type.
 */
public final class Dream {
    public String type, target, label;
    public double importance;      // 0..1
    public double progress;        // 0..1
    public int failures;
    public long cooldownUntil;
    public boolean fulfilled, abandoned;
    // build dreams: chosen site, rotation and palette (so the plan stays the same across sessions)
    public Integer sx, sy, sz; public String rotation, palette; public int materialRuns;
    public Dream() {}
    public Dream(String type, String target, String label, double importance) { this.type = type; this.target = target; this.label = label; this.importance = importance; }
    public boolean active(long now) { return !fulfilled && !abandoned && now >= cooldownUntil; }
}
