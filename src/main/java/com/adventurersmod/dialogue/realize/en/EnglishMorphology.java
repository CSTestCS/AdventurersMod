package com.adventurersmod.dialogue.realize.en;

import com.google.gson.*;
import java.util.*;

/** English inflection: verb tenses/agreement, noun plurals, articles, number words. Irregulars come from data. */
public final class EnglishMorphology {
    public enum Agr { S1, P1, S2, S3, P3 }
    private final Map<String, String[]> irregularVerbs = new HashMap<>();
    private final Map<String, String> irregularNouns = new HashMap<>();
    private final Set<String> uncountable = new HashSet<>();
    private final Set<String> anExceptions = new HashSet<>(), aExceptions = new HashSet<>();

    public EnglishMorphology(JsonObject data) {
        if (data == null) data = new JsonObject();
        if (data.has("verbs")) for (var e : data.getAsJsonObject("verbs").entrySet()) {
            JsonArray a = e.getValue().getAsJsonArray(); irregularVerbs.put(e.getKey(), new String[]{a.get(0).getAsString(), a.get(1).getAsString()});
        }
        if (data.has("nouns")) for (var e : data.getAsJsonObject("nouns").entrySet()) irregularNouns.put(e.getKey(), e.getValue().getAsString());
        if (data.has("uncountable")) data.getAsJsonArray("uncountable").forEach(x -> uncountable.add(x.getAsString()));
        if (data.has("an")) data.getAsJsonArray("an").forEach(x -> anExceptions.add(x.getAsString()));
        if (data.has("a")) data.getAsJsonArray("a").forEach(x -> aExceptions.add(x.getAsString()));
    }

    // ---------------------------------------------------------- verbs (multiword lemmas inflect the head word)
    private static String[] split(String lemma) { int i = lemma.indexOf(' '); return i < 0 ? new String[]{lemma, ""} : new String[]{lemma.substring(0, i), lemma.substring(i)}; }

    public String be(boolean past, Agr a) {
        if (past) return a == Agr.S1 || a == Agr.S3 ? "was" : "were";
        return a == Agr.S1 ? "am" : a == Agr.S3 ? "is" : "are";
    }
    public String have(boolean past, Agr a) { return past ? "had" : a == Agr.S3 ? "has" : "have"; }
    public String doAux(boolean past, Agr a) { return past ? "did" : a == Agr.S3 ? "does" : "do"; }

    public String present(String lemma, Agr a) {
        String[] s = split(lemma); String v = s[0];
        if (v.equals("be")) return be(false, a) + s[1];
        if (a != Agr.S3) return lemma;
        String f;
        if (v.equals("have")) f = "has"; else if (v.equals("do")) f = "does"; else if (v.equals("go")) f = "goes";
        else if (v.matches(".*(s|x|z|ch|sh|o)$")) f = v + "es";
        else if (v.matches(".*[^aeiou]y$")) f = v.substring(0, v.length() - 1) + "ies";
        else f = v + "s";
        return f + s[1];
    }
    public String past(String lemma, Agr a) {
        String[] s = split(lemma); String v = s[0];
        if (v.equals("be")) return be(true, a) + s[1];
        String[] irr = irregularVerbs.get(v);
        return (irr != null ? irr[0] : regularPast(v)) + s[1];
    }
    public String participle(String lemma) {
        String[] s = split(lemma); String v = s[0];
        if (v.equals("be")) return "been" + s[1];
        String[] irr = irregularVerbs.get(v);
        return (irr != null ? irr[1] : regularPast(v)) + s[1];
    }
    public String gerund(String lemma) {
        String[] s = split(lemma); String v = s[0], f;
        if (v.endsWith("ie")) f = v.substring(0, v.length() - 2) + "ying";
        else if (v.endsWith("e") && !v.endsWith("ee") && !v.endsWith("ye") && !v.endsWith("oe") && v.length() > 2) f = v.substring(0, v.length() - 1) + "ing";
        else if (doubles(v)) f = v + v.charAt(v.length() - 1) + "ing";
        else f = v + "ing";
        return f + s[1];
    }
    private String regularPast(String v) {
        if (v.endsWith("e")) return v + "d";
        if (v.matches(".*[^aeiou]y$")) return v.substring(0, v.length() - 1) + "ied";
        if (doubles(v)) return v + v.charAt(v.length() - 1) + "ed";
        return v + "ed";
    }
    private static boolean doubles(String v) {
        if (v.length() < 3) return false;
        char c = v.charAt(v.length() - 1), b = v.charAt(v.length() - 2), a = v.charAt(v.length() - 3);
        if ("wxy".indexOf(c) >= 0 || isVowel(c) || !isVowel(b) || isVowel(a)) return false;
        int groups = 0; boolean prev = false;
        for (char ch : v.toCharArray()) { boolean vw = isVowel(ch); if (vw && !prev) groups++; prev = vw; }
        return groups == 1;
    }
    private static boolean isVowel(char c) { return "aeiou".indexOf(c) >= 0; }

    // ---------------------------------------------------------- nouns
    public boolean isUncountable(String noun) { String head = head(noun); return uncountable.contains(noun) || uncountable.contains(head); }
    private static String head(String noun) { int i = noun.lastIndexOf(' '); return i < 0 ? noun : noun.substring(i + 1); }
    public String plural(String noun) {
        if (irregularNouns.containsKey(noun)) return irregularNouns.get(noun);
        int i = noun.lastIndexOf(' ');
        String pre = i < 0 ? "" : noun.substring(0, i + 1), h = i < 0 ? noun : noun.substring(i + 1);
        if (irregularNouns.containsKey(h)) return pre + irregularNouns.get(h);
        if (isUncountable(h)) return noun;
        String f;
        if (h.matches(".*(s|x|z|ch|sh)$")) f = h + "es";
        else if (h.matches(".*[^aeiou]y$")) f = h.substring(0, h.length() - 1) + "ies";
        else if (h.endsWith("fe")) f = h.substring(0, h.length() - 2) + "ves";
        else if (h.endsWith("lf") || h.endsWith("rf")) f = h.substring(0, h.length() - 1) + "ves";
        else f = h + "s";
        return pre + f;
    }
    public String article(String nextWord) {
        String w = nextWord.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9].*$", "");
        for (String e : anExceptions) if (w.startsWith(e)) return "an";
        for (String e : aExceptions) if (w.startsWith(e)) return "a";
        if (w.isEmpty()) return "a";
        if (Character.isDigit(w.charAt(0))) return w.startsWith("8") || w.startsWith("11") || w.startsWith("18") ? "an" : "a";
        return "aeiou".indexOf(w.charAt(0)) >= 0 ? "an" : "a";
    }

    private static final String[] NUM = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"};
    public String number(long n) { return n >= 0 && n < NUM.length ? NUM[(int) n] : Long.toString(n); }
}
