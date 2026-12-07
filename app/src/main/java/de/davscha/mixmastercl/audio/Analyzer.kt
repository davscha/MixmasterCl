package de.davscha.mixmastercl.audio

import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Musikalische Analyse eines Songs für den Auto-Mix:
 * Tonart (Camelot), Energie je Takt und Abschnittsgrenzen (Intro, Breakdown, Drop …).
 * Arbeitet auf der dekodierten PCM-Datei, heruntergerechnet auf 11 025 Hz Mono.
 */
object Analyzer {

    class Result(
        val camelot: String?,
        val keyName: String?,
        val loudnessDb: Float,
        val brightness: Float,
        val barEnergy: List<Float>,
        val sections: List<Double>,
    )

    private const val DS = 4                 // 44 100 → 11 025 Hz
    private const val SR = 44100.0 / DS
    private const val N = 4096               // FFT-Länge (~0,37 s)
    private const val HOP = 2048
    private val BAND_EDGES = doubleArrayOf(30.0, 120.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 5500.0)
    private const val NB = 7

    // Tonart-Profile nach Krumhansl–Schmuckler (Gewichtung der 12 Halbtöne)
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val CAMELOT_MAJOR = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)
    private val CAMELOT_MINOR = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)

    fun analyze(
        pcm: ShortBuffer,
        totalFrames: Long,
        bpm: Double,
        firstBeatFrame: Double,
        onProgress: (Float) -> Unit = {},
    ): Result {
        // 1) Mono, 11 025 Hz (Mittelwert über 4 Frames als einfacher Tiefpass)
        val n = (totalFrames / DS).toInt()
        val mono = FloatArray(n)
        for (i in 0 until n) {
            var s = 0
            val base = i * DS * 2
            for (k in 0 until DS) s += pcm.get(base + k * 2) + pcm.get(base + k * 2 + 1)
            mono[i] = s / (DS * 2 * 32768f)
        }
        onProgress(0.15f)

        // 2) Spektrum je Fenster: Bänder, Chroma, Pegel
        val frameCount = max(0, (n - N) / HOP + 1)
        val bands = Array(frameCount) { FloatArray(NB) }
        val chroma = Array(frameCount) { FloatArray(12) }
        val rms = FloatArray(frameCount)
        val window = DoubleArray(N) { 0.5 - 0.5 * cos(2 * PI * it / (N - 1)) }
        val re = DoubleArray(N)
        val im = DoubleArray(N)
        val fft = Fft(N)
        val binHz = SR / N
        val bandOfBin = IntArray(N / 2) { b ->
            val f = b * binHz
            var idx = -1
            for (k in 0 until NB) if (f >= BAND_EDGES[k] && f < BAND_EDGES[k + 1]) idx = k
            idx
        }
        val pcOfBin = IntArray(N / 2) { b ->
            val f = b * binHz
            if (f < 65.0 || f > 2100.0) -1
            else ((12 * ln(f / 440.0) / ln(2.0)).roundToInt() + 69).mod(12)
        }
        for (fi in 0 until frameCount) {
            val off = fi * HOP
            var e = 0.0
            for (k in 0 until N) {
                val x = mono[off + k].toDouble()
                e += x * x
                re[k] = x * window[k]; im[k] = 0.0
            }
            rms[fi] = sqrt(e / N).toFloat()
            fft.transform(re, im)
            val be = bands[fi]
            val ch = chroma[fi]
            for (b in 1 until N / 2) {
                val mag2 = re[b] * re[b] + im[b] * im[b]
                val bi = bandOfBin[b]
                if (bi >= 0) be[bi] += mag2.toFloat()
                val pc = pcOfBin[b]
                if (pc >= 0) ch[pc] += sqrt(mag2).toFloat()
            }
            if (fi % 64 == 0) onProgress(0.15f + 0.6f * fi / max(1, frameCount))
        }

        // 3) Tonart aus dem Chroma der lauteren Passagen
        val sortedRms = rms.sortedArray()
        val gate = if (sortedRms.isNotEmpty()) sortedRms[sortedRms.size / 3] else 0f
        val total = DoubleArray(12)
        for (fi in 0 until frameCount) if (rms[fi] >= gate) for (k in 0 until 12) total[k] += chroma[fi][k].toDouble()
        var bestKey = -1
        var bestCorr = -2.0
        for (root in 0 until 12) {
            val cMaj = corr(total, MAJOR, root)
            if (cMaj > bestCorr) { bestCorr = cMaj; bestKey = root }
            val cMin = corr(total, MINOR, root)
            if (cMin > bestCorr) { bestCorr = cMin; bestKey = 12 + root }
        }
        val camelot: String?
        val keyName: String?
        if (bestKey < 0 || total.sum() <= 0.0) { camelot = null; keyName = null }
        else if (bestKey < 12) { camelot = "${CAMELOT_MAJOR[bestKey]}B"; keyName = NAMES[bestKey] }
        else { val r = bestKey - 12; camelot = "${CAMELOT_MINOR[r]}A"; keyName = NAMES[r] + "m" }

        // 4) Merkmale je Takt (4 Beats)
        val barLen = 4 * SR * 60.0 / bpm
        val bar0 = firstBeatFrame / DS
        val nBars = max(0, ((n - bar0) / barLen).toInt())
        val dims = NB + 12
        val feat = Array(nBars) { DoubleArray(dims) }
        val barDb = DoubleArray(nBars)
        var brightSum = 0.0
        var brightCnt = 0
        for (bi in 0 until nBars) {
            val s = bar0 + bi * barLen
            val e = s + barLen
            val f0 = max(0, ((s - N / 2) / HOP).toInt())
            val f1 = min(frameCount - 1, ((e - N / 2) / HOP).toInt())
            var cnt = 0
            var r2 = 0.0
            for (fi in f0..f1) {
                val c = fi * HOP + N / 2
                if (c < s || c >= e) continue
                cnt++
                var bandTotal = 0.0
                for (k in 0 until NB) {
                    feat[bi][k] += log10(bands[fi][k] + 1e-9)
                    bandTotal += bands[fi][k]
                }
                if (bandTotal > 0) { brightSum += (bands[fi][5] + bands[fi][6]) / bandTotal; brightCnt++ }
                val cs = chroma[fi].sum().coerceAtLeast(1e-9f)
                for (k in 0 until 12) feat[bi][NB + k] += chroma[fi][k] / cs
                r2 += rms[fi].toDouble() * rms[fi]
            }
            if (cnt > 0) {
                for (k in 0 until dims) feat[bi][k] /= cnt
                barDb[bi] = 10 * log10(r2 / cnt + 1e-12)
            } else barDb[bi] = -90.0
        }
        onProgress(0.85f)

        // 5) Energie je Takt, robust normiert (5.–95. Perzentil)
        val sortedDb = barDb.sortedArray()
        val lo = if (nBars > 0) sortedDb[(nBars * 0.05).toInt()] else 0.0
        val hi = if (nBars > 0) sortedDb[min(nBars - 1, (nBars * 0.95).toInt())] else 1.0
        val energy = List(nBars) { ((barDb[it] - lo) / max(1e-6, hi - lo)).coerceIn(0.0, 1.0).toFloat() }
        val loud = if (nBars > 0) barDb.filter { it > lo }.ifEmpty { barDb.toList() }.average().toFloat() else -60f

        // 6) Abschnittsgrenzen: wo sich Klang & Energie deutlich ändern
        val sections = findSections(feat, barDb, nBars)
        onProgress(1f)

        return Result(
            camelot = camelot,
            keyName = keyName,
            loudnessDb = loud,
            brightness = if (brightCnt > 0) (brightSum / brightCnt).toFloat() else 0f,
            barEnergy = energy,
            sections = sections,
        )
    }

    /** Korrelation zwischen Chroma und um [root] gedrehtem Tonart-Profil. */
    private fun corr(c: DoubleArray, profile: DoubleArray, root: Int): Double {
        val mc = c.average()
        val mp = profile.average()
        var num = 0.0; var dc = 0.0; var dp = 0.0
        for (k in 0 until 12) {
            val a = c[(k + root) % 12] - mc
            val b = profile[k] - mp
            num += a * b; dc += a * a; dp += b * b
        }
        return if (dc <= 0 || dp <= 0) -1.0 else num / sqrt(dc * dp)
    }

    private fun findSections(feat: Array<DoubleArray>, barDb: DoubleArray, nBars: Int): List<Double> {
        if (nBars < 8) return listOf(0.0)
        val dims = feat[0].size + 1
        // Merkmale standardisieren (Pegel kommt als eigene Dimension dazu)
        val x = Array(nBars) { b -> DoubleArray(dims) { d -> if (d < dims - 1) feat[b][d] else barDb[b] } }
        for (d in 0 until dims) {
            var m = 0.0
            for (b in 0 until nBars) m += x[b][d]
            m /= nBars
            var v = 0.0
            for (b in 0 until nBars) v += (x[b][d] - m) * (x[b][d] - m)
            val sd = sqrt(v / nBars).coerceAtLeast(1e-6)
            val w = when {
                d == dims - 1 -> 2.0            // Lautstärke-Sprünge zählen doppelt
                d >= NB -> 0.4                  // Harmonie weniger stark
                else -> 1.0
            }
            for (b in 0 until nBars) x[b][d] = (x[b][d] - m) / sd * w
        }
        // Neuheit an jeder Taktgrenze: Unterschied der 4 Takte davor zu den 4 Takten danach
        val nov = DoubleArray(nBars)
        for (i in 2 until nBars - 1) {
            val w = min(4, min(i, nBars - i))
            var dist = 0.0
            for (d in 0 until dims) {
                var a = 0.0; var b = 0.0
                for (k in 0 until w) { a += x[i - 1 - k][d]; b += x[i + k][d] }
                val diff = (a - b) / w
                dist += diff * diff
            }
            nov[i] = sqrt(dist)
        }
        val mean = nov.average()
        val sd = sqrt(nov.map { (it - mean) * (it - mean) }.average())
        val threshold = mean + 0.3 * sd
        // Kandidaten auf geraden Taktzahlen; Phrasen (4/8 Takte) werden bevorzugt
        val cands = (2 until nBars - 1)
            .filter { it % 2 == 0 && nov[it] > threshold }
            .map { it to nov[it] * when { it % 8 == 0 -> 1.5; it % 4 == 0 -> 1.25; else -> 1.0 } }
            .sortedByDescending { it.second }
        val chosen = ArrayList<Int>()
        val maxCount = max(2, nBars / 8)
        for ((bar, _) in cands) {
            if (chosen.size >= maxCount) break
            if (chosen.all { kotlin.math.abs(it - bar) >= 4 }) chosen += bar
        }
        return (listOf(0) + chosen.sorted()).map { it * 4.0 }
    }
}

/** Einfache Radix-2-FFT (in place). */
class Fft(private val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { -sin(2 * PI * it / n) }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun transform(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val c = cosT[k]; val s = sinT[k]
                    val tr = re[j + half] * c - im[j + half] * s
                    val ti = re[j + half] * s + im[j + half] * c
                    re[j + half] = re[j] - tr; im[j + half] = im[j] - ti
                    re[j] += tr; im[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}
