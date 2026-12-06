package de.davscha.mixmastercl.audio

import de.davscha.mixmastercl.model.PlacedClip
import de.davscha.mixmastercl.model.SAMPLE_RATE
import java.nio.ShortBuffer
import kotlin.math.tanh

/** Unveränderlicher Schnappschuss des Mixes, den der Audio-Thread abspielt. */
class MixPlan(
    val masterBpm: Double,
    val clips: List<PlanClip>,
) {
    val masterFramesPerBeat: Double = SAMPLE_RATE * 60.0 / masterBpm
    val totalBeats: Double = clips.maxOfOrNull { it.placed.endBeat } ?: 0.0
    val totalFrames: Long = (totalBeats * masterFramesPerBeat).toLong()
}

class PlanClip(
    val placed: PlacedClip,
    val pcm: ShortBuffer,
    val pcmFrames: Long,
)

/**
 * Rechnet den Mix blockweise: Jeder Song wird per Resampling auf das Master-Tempo
 * gebracht (wie ein Plattenspieler mit Pitch-Fader) und in den Überblendungen
 * automatisch ein- und ausgeblendet.
 */
class MixEngine {

    private var bufL = FloatArray(0)
    private var bufR = FloatArray(0)

    /** Rendert [n] Frames ab Master-Frame [startFrame] als 16-Bit-Stereo in [out]. */
    fun render(plan: MixPlan, startFrame: Long, n: Int, out: ShortArray) {
        if (bufL.size < n) { bufL = FloatArray(n); bufR = FloatArray(n) }
        java.util.Arrays.fill(bufL, 0, n, 0f)
        java.util.Arrays.fill(bufR, 0, n, 0f)

        val mfpb = plan.masterFramesPerBeat
        val beat0 = startFrame / mfpb
        val beat1 = (startFrame + n) / mfpb

        for (pc in plan.clips) {
            val p = pc.placed
            if (p.endBeat <= beat0 || p.startBeat >= beat1) continue
            val track = p.track
            val tfpb = track.framesPerBeat
            val maxFrame = pc.pcmFrames - 2
            val pcm = pc.pcm
            for (j in 0 until n) {
                val b = (startFrame + j) / mfpb
                if (b < p.startBeat || b >= p.endBeat) continue
                val rel = b - p.startBeat
                val gain = autoVolume(p, rel)
                if (gain <= 0f) continue
                val src = track.firstBeatFrame + (p.clip.inBeat + rel) * tfpb
                if (src < 0 || src >= maxFrame) continue
                val i0 = src.toLong()
                val f = (src - i0).toFloat()
                val idx = (i0 * 2).toInt()
                val l0 = pcm.get(idx); val r0 = pcm.get(idx + 1)
                val l1 = pcm.get(idx + 2); val r1 = pcm.get(idx + 3)
                val l = (l0 + (l1 - l0) * f) / 32768f
                val r = (r0 + (r1 - r0) * f) / 32768f
                bufL[j] += l * gain
                bufR[j] += r * gain
            }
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
        /** Automatische Überblendung (Equal-Power), wie Fusions Standard-Transition. */
        fun autoVolume(p: PlacedClip, rel: Double): Float {
            var g = 1.0
            if (p.fadeInBeats > 0 && rel < p.fadeInBeats) {
                g *= kotlin.math.sin(rel / p.fadeInBeats * Math.PI / 2)
            }
            val len = p.clip.lengthBeats
            if (p.fadeOutBeats > 0 && rel > len - p.fadeOutBeats) {
                g *= kotlin.math.cos((rel - (len - p.fadeOutBeats)) / p.fadeOutBeats * Math.PI / 2)
            }
            return g.toFloat().coerceIn(0f, 1f)
        }
    }
}
