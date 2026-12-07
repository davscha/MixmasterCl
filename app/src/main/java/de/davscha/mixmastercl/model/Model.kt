package de.davscha.mixmastercl.model

import kotlinx.serialization.Serializable

/** Ein analysierter Song in der Bibliothek (wie die Library in MixMeister Fusion). */
@Serializable
data class LibraryTrack(
    val id: String,
    val title: String,
    val artist: String = "",
    /** Anzahl Stereo-Frames der dekodierten PCM-Datei (44,1 kHz). */
    val totalFrames: Long,
    /** BPM laut Beat-Raster (vom Nutzer korrigierbar). */
    val bpm: Double,
    /** Automatisch erkannte BPM. */
    val detectedBpm: Double,
    /** Position des ersten Beats in Frames. */
    val firstBeatFrame: Double,
    // ----- Analyse für den Auto-Mix -----
    /** Stand der Analyse; kleiner als [ANALYSIS_VERSION] = neu analysieren. */
    val analysisVersion: Int = 0,
    /** Tonart im Camelot-System, z. B. „8A“. */
    val camelot: String? = null,
    /** Tonart als Name, z. B. „Am“. */
    val keyName: String? = null,
    /** Mittlere Lautheit in dB (für die Energie-Bewertung). */
    val loudnessDb: Float = 0f,
    /** Anteil hoher Frequenzen 0..1 (hell/treibend). */
    val brightness: Float = 0f,
    /** Energie je Takt 0..1. */
    val barEnergy: List<Float> = emptyList(),
    /** Beginn der Abschnitte in Beats (ab dem ersten Beat), immer mit 0. */
    val sections: List<Double> = emptyList(),
) {
    val analyzed: Boolean get() = analysisVersion >= ANALYSIS_VERSION

    val framesPerBeat: Double get() = SAMPLE_RATE * 60.0 / bpm
    val durationSec: Double get() = totalFrames / SAMPLE_RATE.toDouble()
    /** Spielbare Beats ab dem ersten Beat. */
    val beats: Double get() = (totalFrames - firstBeatFrame) / framesPerBeat
}

/** Ein Eintrag in der Playlist / auf der Timeline. */
@Serializable
data class Clip(
    val id: String,
    val trackId: String,
    /** Überblendung mit dem vorherigen Song in Beats (Transition). */
    val overlapBeats: Double = 32.0,
    /** Start innerhalb des Songs in Beats (Trim). */
    val inBeat: Double = 0.0,
    /** Gespielte Länge in Beats. */
    val lengthBeats: Double,
    /** Lautstärke-Hüllkurve (Beat relativ zum Clip-Start, Wert 0..1). null = automatische Überblendung. */
    val volume: List<EnvPoint>? = null,
    /** EQ-Hüllkurven (Wert 0..1, 0,75 = 0 dB). Leer = neutral. */
    val treble: List<EnvPoint> = emptyList(),
    val mid: List<EnvPoint> = emptyList(),
    val bass: List<EnvPoint> = emptyList(),
) {
    fun envelope(type: EnvType): List<EnvPoint>? = when (type) {
        EnvType.VOLUME -> volume
        EnvType.TREBLE -> treble
        EnvType.MID -> mid
        EnvType.BASS -> bass
    }

    fun withEnvelope(type: EnvType, points: List<EnvPoint>?): Clip = when (type) {
        EnvType.VOLUME -> copy(volume = points)
        EnvType.TREBLE -> copy(treble = points ?: emptyList())
        EnvType.MID -> copy(mid = points ?: emptyList())
        EnvType.BASS -> copy(bass = points ?: emptyList())
    }
}

@Serializable
data class EnvPoint(val beat: Double, val value: Float)

enum class EnvType(val label: String) { VOLUME("VOL"), TREBLE("HI"), MID("MID"), BASS("LO") }

/** Einstellungen eines Kanalzugs (die vier Drehregler links an der Timeline). */
@Serializable
data class LaneMix(
    val gainDb: Float = 0f,
    val trebleDb: Float = 0f,
    val midDb: Float = 0f,
    val bassDb: Float = 0f,
) {
    fun get(type: EnvType) = when (type) {
        EnvType.VOLUME -> gainDb
        EnvType.TREBLE -> trebleDb
        EnvType.MID -> midDb
        EnvType.BASS -> bassDb
    }

    fun with(type: EnvType, db: Float) = when (type) {
        EnvType.VOLUME -> copy(gainDb = db)
        EnvType.TREBLE -> copy(trebleDb = db)
        EnvType.MID -> copy(midDb = db)
        EnvType.BASS -> copy(bassDb = db)
    }
}

const val LANE_COUNT = 4
const val EQ_NEUTRAL = 0.75f

/** EQ-Hüllkurvenwert → dB: 0,75 = 0 dB, 1 = +6 dB, 0 = Kill. */
fun eqDb(v: Float): Float = when {
    v <= 0.02f -> -60f
    v >= EQ_NEUTRAL -> (v - EQ_NEUTRAL) / (1f - EQ_NEUTRAL) * 6f
    else -> (v - EQ_NEUTRAL) / EQ_NEUTRAL * 30f
}

/** Linear interpoliert; vor dem ersten / nach dem letzten Punkt gilt dessen Wert. */
fun List<EnvPoint>.valueAt(beat: Double, default: Float): Float {
    if (isEmpty()) return default
    if (beat <= this[0].beat) return this[0].value
    val last = this[size - 1]
    if (beat >= last.beat) return last.value
    var lo = 0
    var hi = size - 1
    while (hi - lo > 1) {
        val m = (lo + hi) / 2
        if (this[m].beat <= beat) lo = m else hi = m
    }
    val a = this[lo]; val b = this[hi]
    val span = b.beat - a.beat
    if (span <= 0) return b.value
    return a.value + (b.value - a.value) * ((beat - a.beat) / span).toFloat()
}

@Serializable
data class Project(
    val name: String = "Neuer Mix",
    /** Wenn true, wird das Master-Tempo aus dem Median der Songs berechnet. */
    val autoBpm: Boolean = true,
    val masterBpm: Double = 128.0,
    val clips: List<Clip> = emptyList(),
    val lanes: List<LaneMix> = List(LANE_COUNT) { LaneMix() },
    val tempoMode: TempoMode = TempoMode.FOLLOW,
    /** Eigene Tempokurve; null = automatisch aus [tempoMode]. */
    val tempo: List<TempoPoint>? = null,
) {
    fun lane(i: Int): LaneMix = lanes.getOrNull(i) ?: LaneMix()
}

@Serializable
data class Library(val tracks: List<LibraryTrack> = emptyList())

const val SAMPLE_RATE = 44100
const val ANALYSIS_VERSION = 1

/** Ein Clip mit berechneter Lage auf der Timeline (in Master-Beats). */
data class PlacedClip(
    val clip: Clip,
    val track: LibraryTrack,
    val index: Int,
    val startBeat: Double,
    /** tatsächliche Überblendung zum vorherigen Song (begrenzt). */
    val fadeInBeats: Double,
    /** Überblendung zum nächsten Song. */
    val fadeOutBeats: Double,
) {
    val endBeat: Double get() = startBeat + clip.lengthBeats
    /** Songs wechseln zwischen Spur 1 und 2 (wie in Fusion). */
    val lane: Int get() = index % 2

    /** Automatische Equal-Power-Überblendung. */
    fun autoVolume(rel: Double): Float {
        var g = 1.0
        if (fadeInBeats > 0 && rel < fadeInBeats) g *= kotlin.math.sin(rel / fadeInBeats * Math.PI / 2)
        val len = clip.lengthBeats
        if (fadeOutBeats > 0 && rel > len - fadeOutBeats) {
            g *= kotlin.math.cos((rel - (len - fadeOutBeats)) / fadeOutBeats * Math.PI / 2)
        }
        return g.toFloat().coerceIn(0f, 1f)
    }

    fun volumeAt(rel: Double): Float = clip.volume?.valueAt(rel, 1f) ?: autoVolume(rel)

    fun envValueAt(type: EnvType, rel: Double): Float =
        if (type == EnvType.VOLUME) volumeAt(rel) else (clip.envelope(type) ?: emptyList()).valueAt(rel, EQ_NEUTRAL)

    /** Die automatische Überblendung als editierbare Punkte. */
    fun autoVolumePoints(): List<EnvPoint> {
        val len = clip.lengthBeats
        val pts = ArrayList<EnvPoint>()
        if (fadeInBeats > 0) { pts += EnvPoint(0.0, 0f); pts += EnvPoint(fadeInBeats, 1f) } else pts += EnvPoint(0.0, 1f)
        if (fadeOutBeats > 0) { pts += EnvPoint(len - fadeOutBeats, 1f); pts += EnvPoint(len, 0f) } else pts += EnvPoint(len, 1f)
        return pts
    }
}

/** Effektives Master-Tempo eines Projekts. */
fun Project.effectiveBpm(library: Map<String, LibraryTrack>): Double {
    if (!autoBpm) return masterBpm
    val bpms = clips.mapNotNull { library[it.trackId]?.bpm }.sorted()
    if (bpms.isEmpty()) return masterBpm
    val mid = bpms.size / 2
    val median = if (bpms.size % 2 == 1) bpms[mid] else (bpms[mid - 1] + bpms[mid]) / 2.0
    return Math.round(median * 100.0) / 100.0
}

/** Legt die Songs hintereinander auf die Timeline – jeder überlappt mit dem vorherigen. */
fun Project.place(library: Map<String, LibraryTrack>): List<PlacedClip> {
    val valid = clips.filter { library.containsKey(it.trackId) }
    val overlaps = DoubleArray(valid.size)
    for (i in valid.indices) {
        overlaps[i] = if (i == 0) 0.0 else valid[i].overlapBeats
            .coerceAtMost(valid[i - 1].lengthBeats / 2.0)
            .coerceAtMost(valid[i].lengthBeats / 2.0)
            .coerceAtLeast(0.0)
    }
    val result = ArrayList<PlacedClip>(valid.size)
    var start = 0.0
    for (i in valid.indices) {
        if (i > 0) start = result[i - 1].endBeat - overlaps[i]
        result += PlacedClip(
            clip = valid[i],
            track = library.getValue(valid[i].trackId),
            index = i,
            startBeat = start,
            fadeInBeats = overlaps[i],
            fadeOutBeats = if (i + 1 < valid.size) overlaps[i + 1] else 0.0,
        )
    }
    return result
}
