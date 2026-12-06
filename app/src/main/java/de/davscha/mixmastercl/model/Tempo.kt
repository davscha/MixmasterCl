package de.davscha.mixmastercl.model

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** Ein Punkt der Tempokurve: an Mix-Beat [beat] gilt [bpm]. */
@Serializable
data class TempoPoint(val beat: Double, val bpm: Double)

/** Wie das Tempo automatisch entsteht (T03: Controlling Your Tempo). */
@Serializable
enum class TempoMode {
    /** Wie Fusion: jeder Song in seinem Tempo, in der Überblendung gleitend. */
    FOLLOW,
    /** Ein festes Tempo für den ganzen Mix. */
    CONSTANT,
}

const val MIN_BPM = 40.0
const val MAX_BPM = 250.0

/**
 * Tempokarte: zwischen zwei Punkten ändert sich das Tempo linear über die Beats.
 * Damit lässt sich exakt zwischen Beat-Position und Zeit umrechnen.
 */
class TempoMap(points: List<TempoPoint>) {
    private val b: DoubleArray
    private val bpm: DoubleArray
    private val t: DoubleArray // Sekunden am jeweiligen Punkt
    val points: List<TempoPoint>

    init {
        val sorted = points
            .map { it.copy(bpm = it.bpm.coerceIn(MIN_BPM, MAX_BPM), beat = it.beat.coerceAtLeast(0.0)) }
            .sortedBy { it.beat }
            .ifEmpty { listOf(TempoPoint(0.0, 128.0)) }
        val list = if (sorted.first().beat > 0.0) listOf(TempoPoint(0.0, sorted.first().bpm)) + sorted else sorted
        this.points = list
        b = DoubleArray(list.size) { list[it].beat }
        bpm = DoubleArray(list.size) { list[it].bpm }
        t = DoubleArray(list.size)
        for (i in 1 until list.size) t[i] = t[i - 1] + segTime(b[i - 1], bpm[i - 1], b[i], bpm[i])
    }

    private fun segTime(b0: Double, bpm0: Double, b1: Double, bpm1: Double): Double {
        val db = b1 - b0
        if (db <= 0) return 0.0
        val k = (bpm1 - bpm0) / db
        return if (abs(k) < 1e-9) 60.0 * db / bpm0 else 60.0 / k * ln(bpm1 / bpm0)
    }

    /** Index des letzten Punkts mit beat ≤ x. */
    private fun segByBeat(x: Double): Int {
        var lo = 0
        var hi = b.size - 1
        if (x >= b[hi]) return hi
        while (hi - lo > 1) {
            val m = (lo + hi) / 2
            if (b[m] <= x) lo = m else hi = m
        }
        return lo
    }

    fun bpmAt(beat: Double): Double {
        if (beat <= 0) return bpm[0]
        val i = segByBeat(beat)
        if (i == b.size - 1) return bpm[i]
        val f = (beat - b[i]) / (b[i + 1] - b[i])
        return bpm[i] + (bpm[i + 1] - bpm[i]) * f
    }

    /** Sekunden vom Mix-Anfang bis zu [beat]. */
    fun timeAt(beat: Double): Double {
        if (beat <= 0) return beat * 60.0 / bpm[0]
        val i = segByBeat(beat)
        return t[i] + segTime(b[i], bpm[i], beat, bpmAt(beat))
    }

    /** Beat-Position zur Zeit [time] (Sekunden). */
    fun beatAt(time: Double): Double {
        if (time <= 0) return time * bpm[0] / 60.0
        var lo = 0
        var hi = t.size - 1
        if (time >= t[hi]) return b[hi] + (time - t[hi]) * bpm[hi] / 60.0
        while (hi - lo > 1) {
            val m = (lo + hi) / 2
            if (t[m] <= time) lo = m else hi = m
        }
        val i = lo
        val dt = time - t[i]
        val db = b[i + 1] - b[i]
        val k = if (db > 0) (bpm[i + 1] - bpm[i]) / db else 0.0
        return if (abs(k) < 1e-9) b[i] + dt * bpm[i] / 60.0
        else b[i] + bpm[i] * (exp(k * dt / 60.0) - 1.0) / k
    }
}

/** Automatische Tempokurve aus der Playlist. */
fun autoTempo(project: Project, placed: List<PlacedClip>, constantBpm: Double): List<TempoPoint> {
    if (project.tempoMode == TempoMode.CONSTANT || placed.isEmpty()) return listOf(TempoPoint(0.0, constantBpm))
    val pts = ArrayList<TempoPoint>()
    pts += TempoPoint(0.0, placed[0].track.bpm)
    for (i in 1 until placed.size) {
        val p = placed[i]
        val prev = placed[i - 1].track.bpm
        // Tempo gleitet während der Überblendung vom alten zum neuen Song
        pts += TempoPoint(p.startBeat, prev)
        pts += TempoPoint(p.startBeat + p.fadeInBeats, p.track.bpm)
    }
    // doppelte Punkte (z. B. Überblendung 0) zusammenfassen
    return pts.distinctBy { it.beat to it.bpm }
}
