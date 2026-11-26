package com.adventurersmod.persona;

/** A remembered location. */
public final class PlaceMemory {
    public String key, type, name, structureId, dimension;
    public int x, y, z;
    public double danger, loot;
    public long lastVisited;
    public boolean explored, looted;
    public PlaceMemory() {}
    public PlaceMemory(String key, String type, String name, String dim, int x, int y, int z) { this.key = key; this.type = type; this.name = name; this.dimension = dim; this.x = x; this.y = y; this.z = z; }
    public double distSq(double px, double py, double pz) { double dx = x - px, dy = y - py, dz = z - pz; return dx * dx + dy * dy + dz * dz; }
}
