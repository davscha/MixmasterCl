package de.davscha.mixmastercl.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.davscha.mixmastercl.audio.BpmDetector
import de.davscha.mixmastercl.audio.Decoder
import de.davscha.mixmastercl.audio.MixPlan
import de.davscha.mixmastercl.audio.MixPlayer
import de.davscha.mixmastercl.audio.PlanClip
import de.davscha.mixmastercl.model.Clip
import de.davscha.mixmastercl.model.Library
import de.davscha.mixmastercl.model.LibraryTrack
import de.davscha.mixmastercl.model.PlacedClip
import de.davscha.mixmastercl.model.Project
import de.davscha.mixmastercl.model.Store
import de.davscha.mixmastercl.model.effectiveBpm
import de.davscha.mixmastercl.model.place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.floor

data class ImportState(val name: String, val index: Int, val count: Int, val progress: Float)

class MixViewModel(app: Application) : AndroidViewModel(app) {

    val store = Store(app)
    private val player = MixPlayer()

    private val _library = MutableStateFlow(store.loadLibrary())
    val library: StateFlow<Library> = _library.asStateFlow()

    private val _project = MutableStateFlow(store.loadCurrent())
    val project: StateFlow<Project> = _project.asStateFlow()

    private val _placed = MutableStateFlow<List<PlacedClip>>(emptyList())
    val placed: StateFlow<List<PlacedClip>> = _placed.asStateFlow()

    private val _bpm = MutableStateFlow(128.0)
    val bpm: StateFlow<Double> = _bpm.asStateFlow()

    private val _import = MutableStateFlow<ImportState?>(null)
    val importState: StateFlow<ImportState?> = _import.asStateFlow()

    private val _export = MutableStateFlow<Float?>(null)
    val exportProgress: StateFlow<Float?> = _export.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    /** Abspielposition in Master-Beats. */
    private val _position = MutableStateFlow(0.0)
    val position: StateFlow<Double> = _position.asStateFlow()

    private val _selected = MutableStateFlow<String?>(null)
    val selected: StateFlow<String?> = _selected.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Pegel links/rechts 0..1 für die Anzeige rechts neben der Timeline. */
    private val _levels = MutableStateFlow(0f to 0f)
    val levels: StateFlow<Pair<Float, Float>> = _levels.asStateFlow()

    private var pollJob: Job? = null

    init { rebuild(save = false) }

    private fun libMap(): Map<String, LibraryTrack> = _library.value.tracks.associateBy { it.id }

    /** Timeline neu berechnen und dem Player einen neuen Plan geben. */
    private fun rebuild(save: Boolean = true) {
        val lib = libMap()
        val p = _project.value
        val bpm = p.effectiveBpm(lib)
        val placed = p.copy(masterBpm = bpm).place(lib)
        _bpm.value = bpm
        _placed.value = placed
        val planClips = placed.mapNotNull { pc ->
            val buf = store.pcm(pc.track.id) ?: return@mapNotNull null
            PlanClip(pc, buf, buf.capacity() / 2L)
        }
        player.plan = MixPlan(bpm, planClips)
        if (save) {
            val snapshot = p
            viewModelScope.launch(Dispatchers.IO) { runCatching { store.saveCurrent(snapshot) } }
        }
    }

    private fun updateProject(f: (Project) -> Project) {
        _project.value = f(_project.value)
        rebuild()
    }

    fun clearMessage() { _message.value = null }

    // ---------- Import (Episode 1: Songs in die Playlist ziehen) ----------

    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || _import.value != null) return
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            uris.forEachIndexed { i, uri ->
                val (title, artist) = withContext(Dispatchers.IO) { store.readTags(uri) }
                _import.value = ImportState(title, i + 1, uris.size, 0f)
                val id = UUID.randomUUID().toString()
                val result = withContext(Dispatchers.Default) {
                    runCatching {
                        val dec = Decoder().decode(ctx, uri, store.pcmFile(id)) { pr ->
                            _import.value = ImportState(title, i + 1, uris.size, pr)
                        }
                        store.putPeaks(id, dec.peaks)
                        val bpm = BpmDetector.detect(dec.onset)
                        LibraryTrack(
                            id = id, title = title, artist = artist,
                            totalFrames = dec.totalFrames, bpm = bpm.bpm,
                            detectedBpm = bpm.bpm, firstBeatFrame = bpm.firstBeatFrame,
                        )
                    }
                }
                result.onSuccess { track ->
                    _library.value = Library(_library.value.tracks + track)
                    withContext(Dispatchers.IO) { store.saveLibrary(_library.value) }
                }.onFailure {
                    store.deleteTrackFiles(id)
                    _message.value = "„$title“ konnte nicht gelesen werden: ${it.message}"
                }
            }
            _import.value = null
        }
    }

    fun addToMix(track: LibraryTrack) {
        val clip = Clip(
            id = UUID.randomUUID().toString(),
            trackId = track.id,
            overlapBeats = DEFAULT_TRANSITION_BEATS,
            lengthBeats = floor(track.beats).coerceAtLeast(4.0),
        )
        updateProject { it.copy(clips = it.clips + clip) }
    }

    fun removeTrackFromLibrary(trackId: String) {
        stop()
        _library.value = Library(_library.value.tracks.filterNot { it.id == trackId })
        store.saveLibrary(_library.value)
        store.deleteTrackFiles(trackId)
        updateProject { p -> p.copy(clips = p.clips.filterNot { it.trackId == trackId }) }
    }

    // ---------- Playlist ----------

    fun removeClip(id: String) {
        if (_selected.value == id) _selected.value = null
        updateProject { p -> p.copy(clips = p.clips.filterNot { it.id == id }) }
    }

    fun moveClip(id: String, delta: Int) = updateProject { p ->
        val list = p.clips.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return@updateProject p
        val c = list.removeAt(i)
        list.add(j, c)
        p.copy(clips = list)
    }

    fun select(id: String?) { _selected.value = id }

    fun setMasterBpm(auto: Boolean, bpm: Double) =
        updateProject { it.copy(autoBpm = auto, masterBpm = bpm.coerceIn(40.0, 250.0)) }

    /** BPM und Beat-Raster eines Songs korrigieren (falls die Analyse danebenlag). */
    fun updateTrack(id: String, bpm: Double, firstBeatFrame: Double) {
        _library.value = Library(_library.value.tracks.map {
            if (it.id == id) it.copy(bpm = bpm.coerceIn(40.0, 250.0), firstBeatFrame = firstBeatFrame.coerceAtLeast(0.0)) else it
        })
        store.saveLibrary(_library.value)
        // Länge der Clips an das neue Raster anpassen
        val t = libMap()[id]
        updateProject { p ->
            p.copy(clips = p.clips.map { c ->
                if (c.trackId == id && t != null) c.copy(lengthBeats = floor(t.beats - c.inBeat).coerceAtLeast(4.0)) else c
            })
        }
    }

    // ---------- Projekte ----------

    fun newProject() { stop(); _selected.value = null; _project.value = Project(); rebuild() }

    fun renameProject(name: String) = updateProject { it.copy(name = name) }

    fun saveProjectAs(name: String) {
        updateProject { it.copy(name = name) }
        store.saveProjectAs(_project.value)
        _message.value = "Mix „$name“ gespeichert"
    }

    fun openProject(name: String) {
        val p = store.loadProject(name) ?: return
        stop(); _selected.value = null
        _project.value = p
        rebuild()
    }

    fun deleteProject(name: String) = store.deleteProject(name)

    // ---------- Transport ----------

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            _playing.value = false
            pollJob?.cancel()
            _levels.value = 0f to 0f
        } else {
            if (_placed.value.isEmpty()) return
            player.play()
            _playing.value = player.isPlaying
            startPolling()
        }
    }

    fun stop() {
        player.stop()
        _playing.value = false
        pollJob?.cancel()
        _position.value = 0.0
        _levels.value = 0f to 0f
    }

    fun seekBeat(beat: Double) {
        val plan = player.plan ?: return
        val b = beat.coerceIn(0.0, plan.totalBeats)
        player.seek((b * plan.masterFramesPerBeat).toLong())
        _position.value = b
    }

    /** Zum Anfang des vorherigen/nächsten Songs springen (Transport-Tasten). */
    fun skip(dir: Int) {
        val pos = _position.value
        val starts = _placed.value.map { it.startBeat }
        val target = if (dir > 0) starts.firstOrNull { it > pos + 0.5 }
        else starts.lastOrNull { it < pos - 2.0 } ?: 0.0
        if (target != null) seekBeat(target)
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive) {
                val plan = player.plan
                if (plan != null) _position.value = player.positionFrames / plan.masterFramesPerBeat
                _levels.value = player.levelL to player.levelR
                if (!player.isPlaying) { _playing.value = false; _levels.value = 0f to 0f; break }
                delay(33)
            }
        }
    }

    // ---------- Export (Mix aufnehmen) ----------

    fun export(uri: Uri) {
        val plan = player.plan ?: return
        if (plan.clips.isEmpty()) return
        viewModelScope.launch {
            _export.value = 0f
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { os ->
                        MixPlayer.exportWav(plan, os.buffered(1 shl 16)) { _export.value = it }
                    }
                }
            }
            _export.value = null
            _message.value = if (ok.isSuccess) "Mix exportiert" else "Export fehlgeschlagen: ${ok.exceptionOrNull()?.message}"
        }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }

    companion object {
        /** Standard-Transition: 32 Beats = 8 Takte. */
        const val DEFAULT_TRANSITION_BEATS = 32.0
    }
}
