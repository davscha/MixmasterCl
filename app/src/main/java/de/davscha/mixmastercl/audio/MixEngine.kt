package de.davscha.mixmastercl.audio

import de.davscha.mixmastercl.model.EnvType
import de.davscha.mixmastercl.model.LaneMix
import de.davscha.mixmastercl.model.PlacedClip
import de.davscha.mixmastercl.model.SAMPLE_RATE
import de.davscha.mixmastercl.model.TempoMap
import de.davscha.mixmastercl.model.eqDb
import java.nio.ShortBuffer
import kotlin.math.pow
import kotlin.math.tanh

/** Unveränderlicher Schnappschuss des Mixes, den der Audio-Thread abspielt. */
class MixPlan(
    val tempo: TempoMap,
    val clips: List<PlanClip>,
    val lanes: List<LaneMix> = emptyList(),
) {
    val totalBeats: Double = clips.maxOfOrNull { it.placed.endBeat } ?: 0.0
    val totalFrames: Long = (tempo.timeAt(totalBeats) * SAMPLE_RATE).toLong()
    fun lane(i: Int): LaneMix = lanes.getOrNull(i) ?: LaneMix()
    fun frameAt(beat: Double): Long = (tempo.timeAt(beat) * SAMPLE_RATE).toLong()
    fun beatAtFrame(frame: Long): Double = tempo.beatAt(frame.toDouble() / SAMPLE_RATE)
}

class PlanClip(
    val placed: PlacedClip,
    val pcm: ShortBuffer,
    val pcmFrames: Long,
)

/**
 * Rechnet den Mix blockweise: Jeder Song wird per Resampling auf das Master-Tempo
 * gebracht, mit seiner Lautstärke-Hüllkurve gewichtet und durch den 3-Band-EQ
 * (Hüllkurve + Kanalzug-Regler) geschickt.
 */
class MixEngine {

    private var bufL = FloatArray(0)
    private var bufR = FloatArray(0)
    private var beats = DoubleArray(0)
    private val eqs = HashMap<String, ThreeBandEq>()
    private var lastFrame = Long.MIN_VALUE

    /** Rendert [n] Frames ab Master-Frame [startFrame] als 16-Bit-Stereo in [out]. */
    fun render(plan: MixPlan, startFrame: Long, n: Int, out: ShortArray) {
        if (bufL.size < n) { bufL = FloatArray(n); bufR = FloatArray(n) }
        java.util.Arrays.fill(bufL, 0, n, 0f)
        java.util.Arrays.fill(bufR, 0, n, 0f)
        // Sprung (Seek) → Filterzustände verwerfen, sonst knackt es
        if (startFrame != lastFrame) eqs.clear()
        lastFrame = startFrame + n

        // Beat-Position jedes Frames: exakt an den Teilblock-Grenzen, dazwischen linear
        if (beats.size < n + 1) beats = DoubleArray(n + 1)
        var s0 = 0
        var bS = plan.beatAtFrame(startFrame)
        while (s0 < n) {
            val m = minOf(SUB, n - s0)
            val bE = plan.beatAtFrame(startFrame + s0 + m)
            for (k in 0 until m) beats[s0 + k] = bS + (bE - bS) * k / m
            s0 += m
            bS = bE
        }
        beats[n] = bS
        val beat0 = beats[0]
        val beat1 = beats[n]

        for (pc in plan.clips) {
            val p = pc.placed
            if (p.endBeat <= beat0 || p.startBeat >= beat1) continue
            val lane = plan.lane(p.lane)
            val laneGain = dbToGain(lane.gainDb)
            val eq = eqs.getOrPut(p.clip.id) { ThreeBandEq() }
            val track = p.track
            val tfpb = track.framesPerBeat
            val maxFrame = pc.pcmFrames - 2
            val pcm = pc.pcm

            var sub = 0
            while (sub < n) {
                val m = minOf(SUB, n - sub)
                val relA = beats[sub] - p.startBeat
                val relB = beats[sub + m] - p.startBeat
                val relMid = (relA + relB) / 2
                val g0 = p.volumeAt(relA) * laneGain
                val g1 = p.volumeAt(relB) * laneGain
                eq.update(
                    (eqDb(p.envValueAt(EnvType.BASS, relMid)) + lane.bassDb).toDouble(),
                    (eqDb(p.envValueAt(EnvType.MID, relMid)) + lane.midDb).toDouble(),
                    (eqDb(p.envValueAt(EnvType.TREBLE, relMid)) + lane.trebleDb).toDouble(),
                )
                val useEq = !eq.flat
                for (k in 0 until m) {
                    val j = sub + k
                    val b = beats[j]
                    if (b < p.startBeat || b >= p.endBeat) continue
                    val gain = g0 + (g1 - g0) * (k.toFloat() / m)
                    val src = track.firstBeatFrame + (p.clip.inBeat + (b - p.startBeat)) * tfpb
                    if (src < 0 || src >= maxFrame) continue
                    val i0 = src.toLong()
                    val f = (src - i0).toFloat()
                    val idx = (i0 * 2).toInt()
                    val l0 = pcm.get(idx); val r0 = pcm.get(idx + 1)
                    val l1 = pcm.get(idx + 2); val r1 = pcm.get(idx + 3)
                    var l = (l0 + (l1 - l0) * f) / 32768f
                    var r = (r0 + (r1 - r0) * f) / 32768f
                    if (useEq) {
                        l = eq.left(l.toDouble()).toFloat()
                        r = eq.right(r.toDouble()).toFloat()
                    }
                    if (gain <= 0f) continue
                    bufL[j] += l * gain
                    bufR[j] += r * gain
                }
                sub += m
            }
        }
        // Filter von Songs, die nicht mehr laufen, freigeben
        if (eqs.size > 8) {
            val active = plan.clips.filter { it.placed.endBeat > beat0 && it.placed.startBeat < beat1 }.map { it.placed.clip.id }.toSet()
            eqs.keys.retainAll(active)
        }
        for (j in 0 until n) {
            out[j * 2] = toShort(bufL[j])
            out[j * 2 + 1] = toShort(bufR[j])
        }
    }

    private fun toShort(x: Float): Short {
        // weicher Limiter oberhalb von 0,8
        val y = if (x > 0.8f) 0.8f + 0.2f * tanh((x - 0.8f) / 0.2f)
        else if (x < -0.8f) -0.8f + 0.2f * tanh((x + 0.8f) / 0.2f)
        else x
        return (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
    }

    companion object {
        private const val SUB = 128
        fun dbToGain(db: Float): Float = if (db <= -59f) 0f else 10.0.pow(db / 20.0).toFloat()
    }
}
