package de.davscha.mixmastercl.model

import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Automatischer Mix ohne Internet und ohne PC:
 * 1. Reihenfolge finden (Tempo, Tonart, Energiebogen)
 * 2. Schnittpunkte an Abschnittsgrenzen setzen (Outro → Intro)
 * 3. Überblendungen mit Bass-Swap anlegen
 */
object AutoMix {

    enum class Arc(val label: String) {
        RISING("Steigernd"),
        WAVE("Welle"),
        FLAT("Gleichmäßig"),
        KEEP("Reihenfolge behalten"),
    }

    enum class Fade(val label: String, val beats: Int) {
        AUTO("Auto", 0),
        SHORT("16 Beats", 16),
        MID("32 Beats", 32),
        LONG("64 Beats", 64),
    }

    data class Options(
        val arc: Arc = Arc.RISING,
        val fade: Fade = Fade.AUTO,
        val useKey: Boolean = true,
        val bassSwap: Boolean = true,
    )

    /** Tempo-Sprung, ab dem kurz geschnitten statt lang überblendet wird. */
    private const val HARD_CUT_PCT = 0.08

    // ---------------------------------------------------------------- Bewertung

    /** Wie gut passen zwei Tonarten nach dem Camelot-Rad? 1 = perfekt. */
    fun keyMatch(a: String?, b: String?): Double {
        val ka = parse(a) ?: return 0.6
        val kb = parse(b) ?: return 0.6
        val dn = abs(ka.first - kb.first).let { min(it, 12 - it) }
        return when {
            dn == 0 && ka.second == kb.second -> 1.0     // gleiche Tonart
            dn == 1 && ka.second == kb.second -> 0.9     // Nachbar auf dem Rad
            dn == 0 -> 0.8                               // Dur ↔ Moll-Parallele
            dn == 2 && ka.second == kb.second -> 0.5     // „Energy Boost“
            else -> 0.15
        }
    }

    private fun parse(c: String?): Pair<Int, Char>? {
        if (c.isNullOrEmpty()) return null
        val num = c.dropLast(1).toIntOrNull() ?: return null
        return num to c.last()
    }

    private fun tempoPct(a: LibraryTrack, b: LibraryTrack) = abs(b.bpm - a.bpm) / a.bpm

    /** Kosten eines Übergangs a → b (kleiner = besser). */
    private fun pairCost(a: LibraryTrack, b: LibraryTrack, opt: Options): Double {
        val pct = tempoPct(a, b)
        var c = if (pct <= 0.03) 0.0 else (pct - 0.03) * 8.0
        if (pct > HARD_CUT_PCT) c += 0.8
        if (opt.useKey) c += (1.0 - keyMatch(a.camelot, b.camelot)) * 1.2
        // Ausklang von a soll ungefähr zum Anfang von b passen
        val endA = a.barEnergy.takeLast(16).ifEmpty { listOf(0.5f) }.average()
        val startB = b.barEnergy.take(16).ifEmpty { listOf(0.5f) }.average()
        c += abs(endA - startB) * 0.3
        return c
    }

    /** Gesamtenergie je Song, innerhalb der Auswahl auf 0..1 normiert. */
    private fun energies(tracks: List<LibraryTrack>): DoubleArray {
        fun norm(v: List<Double>): List<Double> {
            val lo = v.minOrNull() ?: 0.0
            val hi = v.maxOrNull() ?: 1.0
            return v.map { if (hi - lo < 1e-9) 0.5 else (it - lo) / (hi - lo) }
        }
        val loud = norm(tracks.map { it.loudnessDb.toDouble() })
        val bright = norm(tracks.map { it.brightness.toDouble() })
        val bpm = norm(tracks.map { it.bpm })
        return DoubleArray(tracks.size) { 0.5 * loud[it] + 0.25 * bright[it] + 0.25 * bpm[it] }
    }

    private fun target(arc: Arc, k: Int, n: Int): Double {
        val x = if (n <= 1) 0.0 else k.toDouble() / (n - 1)
        return when (arc) {
            Arc.RISING -> 0.1 + 0.8 * x
            Arc.WAVE -> 0.2 + 0.7 * sin(PI * x)
            else -> 0.5
        }
    }

    // ---------------------------------------------------------------- Reihenfolge

    fun order(tracks: List<LibraryTrack>, opt: Options): List<LibraryTrack> {
        val n = tracks.size
        if (n <= 2 && opt.arc != Arc.RISING) return tracks
        if (opt.arc == Arc.KEEP) return tracks
        val e = energies(tracks)
        val pair = Array(n) { i -> DoubleArray(n) { j -> if (i == j) 0.0 else pairCost(tracks[i], tracks[j], opt) } }
        val arcW = if (opt.arc == Arc.FLAT) 0.0 else 1.5

        fun cost(o: IntArray): Double {
            var c = 0.0
            for (k in o.indices) {
                if (k > 0) c += pair[o[k - 1]][o[k]]
                c += arcW * abs(e[o[k]] - target(opt.arc, k, n))
            }
            return c
        }

        // Gierig von jedem Start-Song aus, das beste Ergebnis behalten
        var best = IntArray(n) { it }
        var bestCost = cost(best)
        for (start in 0 until n) {
            val used = BooleanArray(n)
            val o = IntArray(n)
            o[0] = start; used[start] = true
            for (k in 1 until n) {
                var bj = -1
                var bc = Double.MAX_VALUE
                for (j in 0 until n) if (!used[j]) {
                    val c = pair[o[k - 1]][j] + arcW * abs(e[j] - target(opt.arc, k, n))
                    if (c < bc) { bc = c; bj = j }
                }
                o[k] = bj; used[bj] = true
            }
            val c = cost(o)
            if (c < bestCost) { bestCost = c; best = o }
        }
        // Verbessern: Abschnitte umdrehen und Songs tauschen
        val rnd = Random(42)
        repeat(4000) {
            if (n < 3) return@repeat
            val i = rnd.nextInt(n)
            val j = rnd.nextInt(n)
            if (i == j) return@repeat
            val cand = best.copyOf()
            if (rnd.nextBoolean()) {
                var a = min(i, j); var b = max(i, j)
                while (a < b) { val t = cand[a]; cand[a] = cand[b]; cand[b] = t; a++; b-- }
            } else {
                val t = cand[i]; cand[i] = cand[j]; cand[j] = t
            }
            val c = cost(cand)
            if (c < bestCost) { bestCost = c; best = cand }
        }
        return best.map { tracks[it] }
    }

    // ---------------------------------------------------------------- Schnitte & Überblendungen

    /** Länge des Intros: erste Abschnittsgrenze nach dem Anfang. */
    private fun introBeats(t: LibraryTrack): Double = t.sections.firstOrNull { it > 0 } ?: 32.0

    /** Länge des Outros: Abstand der letzten Abschnittsgrenze zum Ende. */
    private fun outroBeats(t: LibraryTrack): Double {
        val total = floor(t.beats)
        val last = t.sections.lastOrNull { it < total - 8 } ?: (total - 32)
        return total - last
    }

    private fun roundTo16(x: Double) = (floor(x / 16.0) * 16.0)

    private fun transitionBeats(a: LibraryTrack, b: LibraryTrack, opt: Options): Double {
        if (tempoPct(a, b) > HARD_CUT_PCT) return 8.0
        if (opt.fade != Fade.AUTO) return opt.fade.beats.toDouble()
        val l = min(introBeats(b), outroBeats(a))
        return roundTo16(l).coerceIn(16.0, 64.0)
    }

    fun build(order: List<LibraryTrack>, opt: Options): List<Clip> {
        if (order.isEmpty()) return emptyList()
        val n = order.size
        val fades = DoubleArray(n) // Überblendung vom Song i-1 in Song i
        for (i in 1 until n) fades[i] = transitionBeats(order[i - 1], order[i], opt)

        val clips = ArrayList<Clip>(n)
        for (i in 0 until n) {
            val t = order[i]
            val total = floor(t.beats)
            val fadeIn = fades[i]
            val fadeOut = if (i + 1 < n) fades[i + 1] else 0.0
            // Ende: Der Ausstieg beginnt an der letzten passenden Abschnittsgrenze
            var len = total
            if (fadeOut > 0) {
                val minStart = fadeIn + 32.0
                val exit = t.sections.lastOrNull { it >= minStart && it + fadeOut <= total }
                    ?: (floor((total - fadeOut) / 4.0) * 4.0)
                len = (exit + fadeOut).coerceAtMost(total)
                if (len < fadeIn + fadeOut + 16) len = total
            }
            val bass = ArrayList<EnvPoint>()
            if (opt.bassSwap) {
                // Bass des neuen Songs bleibt bis zur Mitte der Überblendung weg …
                if (fadeIn >= 16 && i > 0 && tempoPct(order[i - 1], t) <= HARD_CUT_PCT) {
                    bass += EnvPoint(0.0, 0f)
                    bass += EnvPoint(fadeIn / 2 - 1, 0f)
                    bass += EnvPoint(fadeIn / 2, EQ_NEUTRAL)
                }
                // … und der alte Song gibt ihn genau dort ab
                if (fadeOut >= 16 && i + 1 < n && tempoPct(t, order[i + 1]) <= HARD_CUT_PCT) {
                    if (bass.isEmpty()) bass += EnvPoint(0.0, EQ_NEUTRAL)
                    bass += EnvPoint(len - fadeOut / 2, EQ_NEUTRAL)
                    bass += EnvPoint(len - fadeOut / 2 + 1, 0f)
                }
            }
            clips += Clip(
                id = UUID.randomUUID().toString(),
                trackId = t.id,
                overlapBeats = fadeIn,
                inBeat = 0.0,
                lengthBeats = len,
                bass = bass.sortedBy { it.beat },
            )
        }
        return clips
    }
}
