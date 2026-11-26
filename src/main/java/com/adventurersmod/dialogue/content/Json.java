package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.util.*;

final class Json {
    static String str(JsonObject o, String k, String def) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def; }
    static double num(JsonObject o, String k, double def) { return o.has(k) ? o.get(k).getAsDouble() : def; }
    static int integer(JsonObject o, String k, int def) { return o.has(k) ? o.get(k).getAsInt() : def; }
    static boolean bool(JsonObject o, String k, boolean def) { return o.has(k) ? o.get(k).getAsBoolean() : def; }
    static List<String> strList(JsonObject o, String k) {
        List<String> l = new ArrayList<>();
        if (!o.has(k)) return l;
        JsonElement e = o.get(k);
        if (e.isJsonArray()) e.getAsJsonArray().forEach(x -> l.add(x.getAsString())); else l.add(e.getAsString());
        return l;
    }
    static Map<String, Double> numMap(JsonObject o, String k) {
        Map<String, Double> m = new LinkedHashMap<>();
        if (o.has(k) && o.get(k).isJsonObject()) for (var e : o.getAsJsonObject(k).entrySet()) m.put(e.getKey(), e.getValue().getAsDouble());
        return m;
    }
}
