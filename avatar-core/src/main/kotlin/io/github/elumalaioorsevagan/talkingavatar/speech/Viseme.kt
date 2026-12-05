package io.github.elumalaioorsevagan.talkingavatar.speech

/**
 * Canonical mouth shapes (the 15-viseme set used by Oculus/Meta lip sync).
 * It covers the 8 basic shapes: SIL, PP (P/B/M), FF (F/V), TH, AA, E (EE), OH, OU (OO).
 */
public enum class Viseme {
    /** Silence / mouth at rest. */
    SIL,
    /** P, B, M: lips closed. */
    PP,
    /** F, V: lower lip to upper teeth. */
    FF,
    /** TH. */
    TH,
    /** D, T. */
    DD,
    /** K, G. */
    KK,
    /** CH, J, SH. */
    CH,
    /** S, Z. */
    SS,
    /** N, L. */
    NN,
    /** R. */
    RR,
    /** A (as in "car"). */
    AA,
    /** E (as in "bed"); also accepted as "EE". */
    E,
    /** I (as in "tip"). */
    IH,
    /** O (as in "toe"). */
    OH,
    /** U (as in "book"); also accepted as "OO". */
    OU;

    public companion object {
        private val aliases: Map<String, Viseme> = buildMap {
            Viseme.entries.forEach { put(it.name, it) }
            put("EE", E)
            put("OO", OU)
            put("SILENCE", SIL)
            put("SIL", SIL)
            put("IY", IH)
            put("UW", OU)
        }

        /**
         * Parses a viseme name, ignoring case. Also accepts Oculus lowercase names
         * (`sil`, `aa`, `ih`, `ou`, `kk`, `nn`) and the aliases `EE`, `OO`.
         * Returns `null` for unknown names.
         */
        public fun fromName(name: String): Viseme? = aliases[name.trim().uppercase()]
    }
}

/**
 * One viseme onset, at [timeMs] relative to the start of the audio (sample 0 of playback).
 * @property weight peak weight in `0f..1f`
 */
public data class VisemeEvent(
    val timeMs: Long,
    val viseme: Viseme,
    val weight: Float = 1f,
)
