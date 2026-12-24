package com.auvalys.music.feature.sound.eq

/**
 * Reads the AutoEQ / Equalizer APO "ParametricEQ" text format:
 *
 * ```
 * Preamp: -6.2 dB
 * Filter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.71
 * Filter 2: ON PK Fc 210 Hz Gain -2.4 dB Q 0.70
 * ```
 *
 * Types PK, LSC, HSC, LPQ, HPQ. Filter lines without "ON" are skipped; other "key: value" lines are kept as metadata.
 * Written with plain token splitting (no regular expressions).
 */
object ParametricEq {
    /** Why a file was refused; [index] is the 1-based filter number, [text] the offending text. */
    enum class Problem { NO_FILTERS, TOO_MANY_FILTERS, PREAMP, FREQUENCY, GAIN, Q, LINE, TYPE }

    class ParseException(val problem: Problem, val index: Int = 0, val text: String = "") : Exception("$problem $index $text")

    class Result(val preampDb: Double, val bands: List<EqBand>, val meta: Map<String, String>)

    const val MAX_BANDS = 20

    /** Parses [text]; throws [ParseException] naming the first problem. */
    fun parse(text: String): Result {
        var preamp = 0.0
        val bands = ArrayList<EqBand>()
        val meta = LinkedHashMap<String, String>()
        var filterNumber = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim().trimStart('﻿')
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val colon = line.indexOf(':')
            val key = if (colon > 0) line.substring(0, colon).trim() else ""
            val value = if (colon > 0) line.substring(colon + 1).trim() else line
            when {
                key.equals("preamp", ignoreCase = true) -> {
                    val db = number(firstToken(value)) ?: throw ParseException(Problem.PREAMP, 0, value)
                    if (db < -50.0 || db > 50.0) throw ParseException(Problem.PREAMP, 0, value)
                    preamp = db
                }
                key.startsWith("filter", ignoreCase = true) -> {
                    filterNumber++
                    val band = parseFilter(value, filterNumber) ?: continue
                    bands += band
                    if (bands.size > MAX_BANDS) throw ParseException(Problem.TOO_MANY_FILTERS, bands.size)
                }
                key.isNotEmpty() -> meta[key] = value
                else -> Unit // free text without a key: ignored
            }
        }
        if (bands.isEmpty()) throw ParseException(Problem.NO_FILTERS)
        return Result(preamp, bands, meta)
    }

    /** One filter line after "Filter N:"; null when the filter is switched off. */
    private fun parseFilter(value: String, number: Int): EqBand? {
        val tokens = value.split(' ', '\t').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) throw ParseException(Problem.LINE, number, value)
        if (!tokens[0].equals("ON", ignoreCase = true)) return null
        if (tokens.size < 2) throw ParseException(Problem.LINE, number, value)
        val type =
            when (tokens[1].uppercase()) {
                "PK", "PEQ", "PEAK" -> FilterType.PEAK
                "LSC", "LS" -> FilterType.LOW_SHELF
                "HSC", "HS" -> FilterType.HIGH_SHELF
                "LPQ", "LP" -> FilterType.LOW_PASS
                "HPQ", "HP" -> FilterType.HIGH_PASS
                else -> throw ParseException(Problem.TYPE, number, tokens[1])
            }
        var fc: Double? = null
        var gain: Double? = null
        var q: Double? = null
        var i = 2
        while (i < tokens.size) {
            val t = tokens[i]
            val next = tokens.getOrNull(i + 1)
            when {
                t.equals("Fc", ignoreCase = true) -> {
                    fc = number(next) ?: throw ParseException(Problem.FREQUENCY, number, next.orEmpty())
                    i += 2
                }
                t.equals("Gain", ignoreCase = true) -> {
                    gain = number(next) ?: throw ParseException(Problem.GAIN, number, next.orEmpty())
                    i += 2
                }
                t.equals("Q", ignoreCase = true) -> {
                    q = number(next) ?: throw ParseException(Problem.Q, number, next.orEmpty())
                    i += 2
                }
                else -> i++ // units ("Hz", "dB") and unknown words
            }
        }
        val f = fc ?: throw ParseException(Problem.FREQUENCY, number, "")
        if (!(f > 0.0) || f > 100_000.0) throw ParseException(Problem.FREQUENCY, number, f.toString())
        val g = gain ?: 0.0
        val needsGain = type == FilterType.PEAK || type == FilterType.LOW_SHELF || type == FilterType.HIGH_SHELF
        if (needsGain && gain == null) throw ParseException(Problem.GAIN, number, "")
        if (g < -30.0 || g > 30.0) throw ParseException(Problem.GAIN, number, g.toString())
        val needsQ = type == FilterType.PEAK || type == FilterType.LOW_PASS || type == FilterType.HIGH_PASS
        val qv =
            when {
                q != null -> q
                needsQ -> throw ParseException(Problem.Q, number, "")
                else -> 0.71
            }
        if (!(qv > 0.0) || qv > 20.0) throw ParseException(Problem.Q, number, qv.toString())
        return EqBand(type, f, g, qv, enabled = true)
    }

    private fun firstToken(s: String): String? = s.split(' ', '\t').firstOrNull { it.isNotEmpty() }

    private fun number(s: String?): Double? {
        if (s == null) return null
        val v = s.trim().replace(',', '.').toDoubleOrNull() ?: return null
        return if (v.isFinite()) v else null
    }

    /** Profile name from a file name: without ".txt"; "custom_eq" when nothing is left. */
    fun nameFromFile(fileName: String?): String {
        val n = fileName?.trim().orEmpty()
        val base = if (n.endsWith(".txt", ignoreCase = true)) n.dropLast(4) else n
        return base.trim().ifEmpty { "custom_eq" }
    }
}
