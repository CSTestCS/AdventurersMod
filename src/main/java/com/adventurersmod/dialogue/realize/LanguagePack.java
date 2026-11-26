package com.adventurersmod.dialogue.realize;

import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/**
 * Language-specific grammar. The planner and realizer driver are language independent; a pack owns
 * word order, inflection, agreement, reference forms, punctuation and contraction rules.
 */
public interface LanguagePack {
    String locale();

    /** Clause forms the realizer may request. Packs may not support all; they throw RealizationFailure. */
    enum Form { DECL, YNQ, WHQ, IMP, INF, BARE_INF, THAT, GER, BARE, EXIST_Q }

    final class ClauseOpts {
        public Form form = Form.DECL;
        public String modal;            // "can","should","must","might","will","would" or null
        public Proposition.Tense tense; // override
        public Proposition.Aspect aspect;
        public boolean negate;          // flip polarity relative to the proposition
        public String whRole;           // for WHQ
        public boolean inclusiveWe;     // imperative-as-proposal "let's"
        public String subjectOverride;  // "@listener" etc.
        public String adverb;           // pre-verbal adverb ("really", "already")
        public String tail;             // trailing adverbial ("now", "right away")
        public boolean dropOptionalComps;
    }

    final class NpOpts {
        public enum Case { SUBJ, OBJ, POSS }
        public Case grammaticalCase = Case.OBJ;
        public String mode = "auto";    // auto | pronoun | name | def | indef | desc
        public boolean bare;            // no determiner
    }

    /** Realize a proposition as a clause string (no sentence punctuation or capitalization). */
    String clause(Proposition p, ClauseOpts o, RealizerEnv env);

    /** Realize a referring expression. */
    String np(Referent r, NpOpts o, RealizerEnv env);

    /** Join chunks with language-appropriate spacing (attach punctuation, elide). */
    String join(List<String> chunks);

    /** Make a complete sentence from joined text and a mood ("decl","question","exclaim","imperative","trail"). */
    String finishSentence(String text, String mood, RealizerEnv env);

    /** Short form of a value literal (numbers, quantities). */
    String value(Object v, RealizerEnv env);

    /** Pronoun class used for reference ambiguity checks. */
    String pronounClass(Referent r);
}
