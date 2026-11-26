package com.adventurersmod.persona;

import java.util.*;

/** Syllable-based personal names; settlement names. Neutral enough to fit many worlds. */
public final class Names {
    private static final String[] START = {"Al", "Bram", "Cor", "Da", "El", "Fen", "Gar", "Hal", "Is", "Jo", "Ka", "Lor", "Mar", "Nel", "Os", "Pe", "Quin",
        "Ro", "Sa", "Tam", "Ul", "Vi", "Wen", "Ys", "Zan", "Ed", "Mi", "Ari", "Bel", "Cal", "Dor", "Ev", "Fa", "Gwen", "Ha", "Ilse", "Ju", "Kes", "Le", "Mo", "No", "Rhi", "Sel", "Tor", "Wil"};
    private static final String[] END = {"a", "an", "ric", "wyn", "do", "la", "mir", "ra", "sel", "th", "ven", "ny", "o", "ett", "is", "ka", "ion", "ley", "dra", "", "", "ard", "ina", "us", "ia", "ek"};
    private static final String[] PLACE_A = {"Oak", "Stone", "Ash", "River", "Mill", "Elm", "Red", "Frost", "Clay", "Willow", "Iron", "Thorn", "Moss", "Bright", "Cedar", "Copper", "Wheat", "Lantern"};
    private static final String[] PLACE_B = {"vale", "ford", "brook", "field", "hollow", "stead", "wick", "haven", "moor", "crest", "gate", "well", "rest", "reach"};

    public static String person(Random r) {
        String n = START[r.nextInt(START.length)] + END[r.nextInt(END.length)];
        if (n.length() < 3) n += "en";
        return Character.toUpperCase(n.charAt(0)) + n.substring(1).toLowerCase(Locale.ROOT);
    }
    public static String place(Random r) { return PLACE_A[r.nextInt(PLACE_A.length)] + PLACE_B[r.nextInt(PLACE_B.length)]; }
    private Names() {}
}
