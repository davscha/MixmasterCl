package de.davscha.mixmastercl.audio

import de.davscha.mixmastercl.model.SAMPLE_RATE
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Tempo-Erkennung über Autokorrelation der Onset-Hüllkurve
 * und Bestimmung der Beat-Phase (wo liegt der erste Beat?).
 */
object BpmDetector {

    class Result(val bpm: Double, val firstBeatFrame: Double)

    fun detect(onsetRaw: FloatArray, hop: Int = Decoder.ONSET_HOP): Result {
        val hopRate = SAMPLE_RATE.toDouble() / hop
        if (onsetRaw.size < hopRate * 4) return Result(120.0, 0.0)

        // Gleitenden Mittelwert abziehen, damit nur echte Anschläge übrig bleiben
        val n = onsetRaw.size
        val win = (hopRate * 0.4).toInt().coerceAtLeast(3)
        val env = FloatArray(n)
        var sum = 0.0
        for (i in 0 until n) {
            sum += onsetRaw[i]
            if (i >= win) sum -= onsetRaw[i - win]
            val mean = sum / minOf(i + 1, win)
            env[i] = (onsetRaw[i] - mean).toFloat().coerceAtLeast(0f)
        }

        val lagMin = (hopRate * 60.0 / 200.0).toInt()
        val lagMax = (hopRate * 60.0 / 60.0).toInt() + 2
        val ac = DoubleArray(lagMax * 2 + 2)
        for (lag in lagMin..minOf(lagMax * 2 + 1, n - 1)) {
            var s = 0.0
            var i = 0
            val end = n - lag
            while (i < end) { s += env[i] * env[i + lag]; i++ }
            ac[lag] = s / end
        }

        var bestLag = lagMin
        var bestScore = -1.0
        for (lag in lagMin..lagMax) {
            val bpm = 60.0 * hopRate / lag
            // Bevorzugung typischer Tanzmusik-Tempi (um 120 BPM)
            val w = exp(-0.5 * (ln(bpm / 122.0) / ln(2.0) / 0.7).let { it * it })
            val harmonic = if (lag * 2 < ac.size) 0.5 * ac[lag * 2] else 0.0
            val score = (ac[lag] + harmonic) * w
            if (score > bestScore) { bestScore = score; bestLag = lag }
        }
        // Parabolische Verfeinerung
        var lagRefined = bestLag.toDouble()
        if (bestLag > lagMin && bestLag + 1 < ac.size) {
            val a = ac[bestLag - 1]; val b = ac[bestLag]; val c = ac[bestLag + 1]
            val d = a - 2 * b + c
            if (d < 0) lagRefined = bestLag + 0.5 * (a - c) / d
        }
        var bpm = 60.0 * hopRate / lagRefined
        while (bpm < 80.0) bpm *= 2.0
        while (bpm >= 180.0) bpm /= 2.0
        val rounded = bpm.roundToInt().toDouble()
        bpm = if (kotlin.math.abs(bpm - rounded) < 0.25) rounded else Math.round(bpm * 100.0) / 100.0

        val firstBeat = findPhase(env, hopRate, bpm, hop)
        return Result(bpm, firstBeat)
    }

    /** Sucht den Versatz, bei dem das Beat-Raster am meisten Anschläge trifft. */
    fun findPhase(env: FloatArray, hopRate: Double, bpm: Double, hop: Int): Double {
        val period = 60.0 * hopRate / bpm
        val steps = (period * 4).toInt() // Viertel-Hop-Auflösung
        var bestOff = 0.0
        var best = -1.0
        for (s in 0 until steps) {
            val off = s / 4.0
            var sumV = 0.0
            var k = 0
            while (true) {
                val p = off + k * period
                val i = p.toInt()
                if (i + 1 >= env.size) break
                val f = p - i
                sumV += env[i] * (1 - f) + env[i + 1] * f
                k++
            }
            if (sumV > best) { best = sumV; bestOff = off }
        }
        // Onset liegt am Ende des Hops, in dem die Energie stieg → halben Hop zurück
        return ((bestOff - 0.5) * hop).coerceAtLeast(0.0)
    }
}
