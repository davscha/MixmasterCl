package de.davscha.mixmastercl.audio

import de.davscha.mixmastercl.model.SAMPLE_RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Ein Biquad-Filter (Rezepte aus dem „Audio EQ Cookbook“ von R. Bristow-Johnson). */
class Biquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
    private var a1 = 0.0; private var a2 = 0.0
    private var x1L = 0.0; private var x2L = 0.0; private var y1L = 0.0; private var y2L = 0.0
    private var x1R = 0.0; private var x2R = 0.0; private var y1R = 0.0; private var y2R = 0.0

    enum class Kind { LOW_SHELF, PEAK, HIGH_SHELF }

    fun set(kind: Kind, freq: Double, gainDb: Double, q: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2 * PI * freq / SAMPLE_RATE
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2 * q)
        val nb0: Double; val nb1: Double; val nb2: Double
        val na0: Double; val na1: Double; val na2: Double
        when (kind) {
            Kind.PEAK -> {
                nb0 = 1 + alpha * a; nb1 = -2 * cw; nb2 = 1 - alpha * a
                na0 = 1 + alpha / a; na1 = -2 * cw; na2 = 1 - alpha / a
            }
            Kind.LOW_SHELF -> {
                val s = 2 * sqrt(a) * alpha
                nb0 = a * ((a + 1) - (a - 1) * cw + s)
                nb1 = 2 * a * ((a - 1) - (a + 1) * cw)
                nb2 = a * ((a + 1) - (a - 1) * cw - s)
                na0 = (a + 1) + (a - 1) * cw + s
                na1 = -2 * ((a - 1) + (a + 1) * cw)
                na2 = (a + 1) + (a - 1) * cw - s
            }
            Kind.HIGH_SHELF -> {
                val s = 2 * sqrt(a) * alpha
                nb0 = a * ((a + 1) + (a - 1) * cw + s)
                nb1 = -2 * a * ((a - 1) + (a + 1) * cw)
                nb2 = a * ((a + 1) + (a - 1) * cw - s)
                na0 = (a + 1) - (a - 1) * cw + s
                na1 = 2 * ((a - 1) - (a + 1) * cw)
                na2 = (a + 1) - (a - 1) * cw - s
            }
        }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0
        a1 = na1 / na0; a2 = na2 / na0
    }

    fun left(x: Double): Double {
        val y = b0 * x + b1 * x1L + b2 * x2L - a1 * y1L - a2 * y2L
        x2L = x1L; x1L = x; y2L = y1L; y1L = y
        return y
    }

    fun right(x: Double): Double {
        val y = b0 * x + b1 * x1R + b2 * x2R - a1 * y1R - a2 * y2R
        x2R = x1R; x1R = x; y2R = y1R; y1R = y
        return y
    }
}

/** Drei Bänder wie in Fusion: Bass, Mitten, Höhen. */
class ThreeBandEq {
    private val low = Biquad()
    private val mid = Biquad()
    private val high = Biquad()
    private var curLow = Double.NaN
    private var curMid = Double.NaN
    private var curHigh = Double.NaN

    /** true, wenn alle Bänder praktisch neutral sind (dann wird der EQ übersprungen). */
    var flat = true
        private set

    fun update(bassDb: Double, midDb: Double, trebleDb: Double) {
        if (abs(bassDb - curLow) > 0.05 || curLow.isNaN()) { low.set(Biquad.Kind.LOW_SHELF, 220.0, bassDb, 0.707); curLow = bassDb }
        if (abs(midDb - curMid) > 0.05 || curMid.isNaN()) { mid.set(Biquad.Kind.PEAK, 1100.0, midDb, 0.8); curMid = midDb }
        if (abs(trebleDb - curHigh) > 0.05 || curHigh.isNaN()) { high.set(Biquad.Kind.HIGH_SHELF, 4500.0, trebleDb, 0.707); curHigh = trebleDb }
        flat = abs(bassDb) < 0.05 && abs(midDb) < 0.05 && abs(trebleDb) < 0.05
    }

    fun left(x: Double) = high.left(mid.left(low.left(x)))
    fun right(x: Double) = high.right(mid.right(low.right(x)))
}
