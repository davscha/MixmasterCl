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
) {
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
)

@Serializable
data class Project(
    val name: String = "Neuer Mix",
    /** Wenn true, wird das Master-Tempo aus dem Median der Songs berechnet. */
    val autoBpm: Boolean = true,
    val masterBpm: Double = 128.0,
    val clips: List<Clip> = emptyList(),
)

@Serializable
data class Library(val tracks: List<LibraryTrack> = emptyList())

const val SAMPLE_RATE = 44100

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
