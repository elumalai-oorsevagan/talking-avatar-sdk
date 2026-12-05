package io.github.elumalaioorsevagan.talkingavatar.speech

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Result of parsing viseme data: the events plus non-fatal problems that were found. */
public data class VisemeParseResult(
    val events: List<VisemeEvent>,
    val warnings: List<String>,
)

/**
 * Parsers and vendor adapters that turn TTS output into canonical [VisemeEvent]s.
 * All functions return events sorted by time with negative times dropped.
 */
public object VisemeParsers {

    /**
     * Parses the SDK's generic format: a JSON array of `{"timeMs":120,"viseme":"PP"}` objects
     * (optional `"weight"`). Unknown viseme names become [Viseme.SIL] and add a warning.
     *
     * @throws IllegalArgumentException if [json] isn't a JSON array of objects with these fields
     */
    public fun parseJson(json: String): VisemeParseResult {
        val array = try {
            JSONArray(json)
        } catch (e: JSONException) {
            throw IllegalArgumentException("Viseme JSON must be an array: ${e.message}", e)
        }
        val warnings = mutableListOf<String>()
        val events = ArrayList<VisemeEvent>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
                ?: throw IllegalArgumentException("Viseme JSON element $i is not an object")
            if (!obj.has("timeMs") || !obj.has("viseme")) {
                throw IllegalArgumentException("Viseme JSON element $i needs \"timeMs\" and \"viseme\"")
            }
            val time = obj.getLong("timeMs")
            val name = obj.getString("viseme")
            val viseme = Viseme.fromName(name) ?: run {
                warnings += "Unknown viseme '$name' at index $i, using SIL"
                Viseme.SIL
            }
            val weight = obj.optDouble("weight", 1.0).toFloat()
            events += VisemeEvent(time, viseme, weight)
        }
        return normalize(events, warnings)
    }

    /**
     * Converts Azure Speech viseme events (`VisemeReceived`: audio offset in 100-ns ticks and a
     * viseme ID 0–21) into canonical events.
     */
    public fun fromAzure(events: List<Pair<Long, Int>>): VisemeParseResult {
        val warnings = mutableListOf<String>()
        val out = events.map { (ticks, id) ->
            val viseme = AZURE_IDS.getOrNull(id) ?: run {
                warnings += "Unknown Azure viseme id $id, using SIL"
                Viseme.SIL
            }
            VisemeEvent(ticks / 10_000L, viseme)
        }
        return normalize(out, warnings)
    }

    /**
     * Parses Amazon Polly speech marks (JSON Lines, one object per line, for example
     * `{"time":125,"type":"viseme","value":"p"}`). Non-viseme marks are ignored.
     */
    public fun fromPollySpeechMarks(jsonLines: String): VisemeParseResult {
        val warnings = mutableListOf<String>()
        val out = mutableListOf<VisemeEvent>()
        jsonLines.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, line ->
            val obj = try {
                JSONObject(line)
            } catch (e: JSONException) {
                throw IllegalArgumentException("Polly speech mark line $i is not JSON: ${e.message}", e)
            }
            if (obj.optString("type") != "viseme") return@forEachIndexed
            val value = obj.getString("value")
            val viseme = POLLY[value] ?: run {
                warnings += "Unknown Polly viseme '$value', using SIL"
                Viseme.SIL
            }
            out += VisemeEvent(obj.getLong("time"), viseme)
        }
        return normalize(out, warnings)
    }

    /** Sorts by time (stable), drops negative times and clamps weights to `0f..1f`. */
    public fun normalize(events: List<VisemeEvent>): VisemeParseResult = normalize(events, mutableListOf())

    private fun normalize(events: List<VisemeEvent>, warnings: MutableList<String>): VisemeParseResult {
        val negatives = events.count { it.timeMs < 0 }
        if (negatives > 0) warnings += "Dropped $negatives viseme event(s) with negative time"
        val outOfRange = events.count { it.weight !in 0f..1f || it.weight.isNaN() }
        if (outOfRange > 0) warnings += "Clamped $outOfRange viseme weight(s) to 0..1"
        val sorted = events
            .filter { it.timeMs >= 0 }
            .map { if (it.weight in 0f..1f) it else it.copy(weight = if (it.weight.isNaN()) 0f else it.weight.coerceIn(0f, 1f)) }
            .sortedBy { it.timeMs }
        return VisemeParseResult(sorted, warnings.toList())
    }

    /** Azure viseme ID (index) → canonical viseme. Based on Azure's documented en-US ID table. */
    private val AZURE_IDS: List<Viseme> = listOf(
        Viseme.SIL, // 0 silence
        Viseme.AA,  // 1 æ ə ʌ
        Viseme.AA,  // 2 ɑ
        Viseme.OH,  // 3 ɔ
        Viseme.E,   // 4 ɛ ʊ
        Viseme.RR,  // 5 ɝ
        Viseme.IH,  // 6 j i ɪ
        Viseme.OU,  // 7 w u
        Viseme.OH,  // 8 o
        Viseme.AA,  // 9 aʊ
        Viseme.OH,  // 10 ɔɪ
        Viseme.AA,  // 11 aɪ
        Viseme.KK,  // 12 h
        Viseme.RR,  // 13 ɹ
        Viseme.NN,  // 14 l
        Viseme.SS,  // 15 s z
        Viseme.CH,  // 16 ʃ tʃ dʒ ʒ
        Viseme.TH,  // 17 ð
        Viseme.FF,  // 18 f v
        Viseme.DD,  // 19 d t n θ
        Viseme.KK,  // 20 k g ŋ
        Viseme.PP,  // 21 p b m
    )

    private val POLLY: Map<String, Viseme> = mapOf(
        "p" to Viseme.PP, "t" to Viseme.DD, "S" to Viseme.CH, "T" to Viseme.TH,
        "f" to Viseme.FF, "k" to Viseme.KK, "i" to Viseme.IH, "r" to Viseme.RR,
        "s" to Viseme.SS, "u" to Viseme.OU, "@" to Viseme.AA, "a" to Viseme.AA,
        "e" to Viseme.E, "E" to Viseme.E, "o" to Viseme.OH, "O" to Viseme.OH,
        "sil" to Viseme.SIL,
    )
}
