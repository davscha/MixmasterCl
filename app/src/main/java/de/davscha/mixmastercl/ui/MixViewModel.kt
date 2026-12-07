package de.davscha.mixmastercl.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.davscha.mixmastercl.audio.Analyzer
import de.davscha.mixmastercl.audio.BpmDetector
import de.davscha.mixmastercl.model.ANALYSIS_VERSION
import de.davscha.mixmastercl.model.AutoMix
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import de.davscha.mixmastercl.audio.Decoder
import de.davscha.mixmastercl.audio.MixPlan
import de.davscha.mixmastercl.audio.MixPlayer
import de.davscha.mixmastercl.audio.PlanClip
import de.davscha.mixmastercl.model.Clip
import de.davscha.mixmastercl.model.EnvPoint
import de.davscha.mixmastercl.model.EnvType
import de.davscha.mixmastercl.model.Library
import de.davscha.mixmastercl.model.LibraryTrack
import de.davscha.mixmastercl.model.PlacedClip
import de.davscha.mixmastercl.model.Project
import de.davscha.mixmastercl.model.Store
import de.davscha.mixmastercl.model.effectiveBpm
import de.davscha.mixmastercl.model.MAX_BPM
import de.davscha.mixmastercl.model.MIN_BPM
import de.davscha.mixmastercl.model.TempoMap
import de.davscha.mixmastercl.model.TempoMode
import de.davscha.mixmastercl.model.TempoPoint
import de.davscha.mixmastercl.model.autoTempo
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

    /** Tempokarte des Mixes (Beat ↔ Zeit, aktuelles BPM). */
    private val _tempo = MutableStateFlow(TempoMap(listOf(TempoPoint(0.0, 128.0))))
    val tempo: StateFlow<TempoMap> = _tempo.asStateFlow()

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
    private var saveJob: Job? = null

    /** Welche Hüllkurve auf der Timeline angezeigt und bearbeitet wird (T02). */
    private val _envMode = MutableStateFlow(EnvType.VOLUME)
    val envMode: StateFlow<EnvType> = _envMode.asStateFlow()

    init {
        rebuild(save = false)
        // Songs aus älteren Versionen still im Hintergrund nachanalysieren
        viewModelScope.launch {
            delay(1500)
            ensureAnalyzed(_library.value.tracks, showDialog = false)
        }
    }

    private fun libMap(): Map<String, LibraryTrack> = _library.value.tracks.associateBy { it.id }

    /** Timeline neu berechnen und dem Player einen neuen Plan geben. */
    private fun rebuild(save: Boolean = true) {
        val lib = libMap()
        val p = _project.value
        val bpm = p.effectiveBpm(lib)
        val placed = p.place(lib)
        _bpm.value = bpm
        _placed.value = placed
        val tempo = TempoMap(p.tempo ?: autoTempo(p, placed, bpm))
        _tempo.value = tempo
        val planClips = placed.mapNotNull { pc ->
            val buf = store.pcm(pc.track.id) ?: return@mapNotNull null
            PlanClip(pc, buf, buf.capacity() / 2L)
        }
        player.plan = MixPlan(tempo, planClips, p.lanes)
        if (save) {
            // gebündelt speichern, damit Ziehen von Punkten nicht ständig schreibt
            saveJob?.cancel()
            saveJob = viewModelScope.launch {
                delay(600)
                val snapshot = _project.value
                withContext(Dispatchers.IO) { runCatching { store.saveCurrent(snapshot) } }
            }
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
                            _import.value = ImportState(title, i + 1, uris.size, pr * 0.7f)
                        }
                        store.putPeaks(id, dec.peaks)
                        val bpm = BpmDetector.detect(dec.onset)
                        val raw = LibraryTrack(
                            id = id, title = title, artist = artist,
                            totalFrames = dec.totalFrames, bpm = bpm.bpm,
                            detectedBpm = bpm.bpm, firstBeatFrame = bpm.firstBeatFrame,
                        )
                        // Tonart, Energie und Aufbau gleich mit analysieren
                        runCatching {
                            analyzeBlocking(raw) { pr -> _import.value = ImportState(title, i + 1, uris.size, 0.7f + pr * 0.3f) }
                        }.getOrDefault(raw)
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
        if (i < 0) return@updateProject p
        val j = (i + delta).coerceIn(0, list.size - 1)
        if (j == i) return@updateProject p
        val c = list.removeAt(i)
        list.add(j, c)
        p.copy(clips = list)
    }

    fun select(id: String?) { _selected.value = id }

    fun setMasterBpm(auto: Boolean, bpm: Double) =
        updateProject { it.copy(autoBpm = auto, masterBpm = bpm.coerceIn(40.0, 250.0)) }

    // ---------- Tempo (T03: Controlling Your Tempo) ----------

    fun setTempo(mode: TempoMode, autoMedian: Boolean, bpm: Double, resetCurve: Boolean) = updateProject {
        it.copy(
            tempoMode = mode, autoBpm = autoMedian, masterBpm = bpm.coerceIn(MIN_BPM, MAX_BPM),
            tempo = if (resetCurve) null else it.tempo,
        )
    }

    private fun editTempo(f: (List<TempoPoint>) -> List<TempoPoint>) = updateProject { p ->
        p.copy(tempo = f(_tempo.value.points).sortedBy { it.beat })
    }

    fun addTempoPoint(beat: Double, bpm: Double): Int {
        val pt = TempoPoint(beat.coerceAtLeast(0.0), bpm.coerceIn(MIN_BPM, MAX_BPM))
        var index = 0
        editTempo { list -> (list + pt).sortedBy { it.beat }.also { index = it.indexOf(pt) } }
        return index
    }

    fun moveTempoPoint(index: Int, beat: Double, bpm: Double) = editTempo { list ->
        if (index !in list.indices) return@editTempo list
        val lo = if (index > 0) list[index - 1].beat else 0.0
        val hi = if (index < list.size - 1) list[index + 1].beat else Double.MAX_VALUE
        // der erste Punkt bleibt bei Beat 0
        val b = if (index == 0) 0.0 else beat.coerceIn(lo, hi)
        list.toMutableList().also { it[index] = TempoPoint(b, bpm.coerceIn(MIN_BPM, MAX_BPM)) }
    }

    fun removeTempoPoint(index: Int) = editTempo { list ->
        if (index <= 0 || index !in list.indices || list.size <= 1) list else list.filterIndexed { i, _ -> i != index }
    }

    fun resetTempo() = updateProject { it.copy(tempo = null) }

    /** BPM und Beat-Raster eines Songs korrigieren (falls die Analyse danebenlag). */
    fun updateTrack(id: String, bpm: Double, firstBeatFrame: Double) {
        _library.value = Library(_library.value.tracks.map {
            if (it.id == id) it.copy(bpm = bpm.coerceIn(40.0, 250.0), firstBeatFrame = firstBeatFrame.coerceAtLeast(0.0)) else it
        })
        store.saveLibrary(_library.value)
        // neues Beat-Raster → Abschnitte neu bestimmen
        viewModelScope.launch {
            libMap()[id]?.let { t -> ensureAnalyzed(listOf(t.copy(analysisVersion = 0)), showDialog = false) }
        }
        // Länge der Clips an das neue Raster anpassen
        val t = libMap()[id]
        updateProject { p ->
            p.copy(clips = p.clips.map { c ->
                if (c.trackId == id && t != null) c.copy(lengthBeats = floor(t.beats - c.inBeat).coerceAtLeast(4.0)) else c
            })
        }
    }

    // ---------- Hüllkurven & Kanalzüge (T02: Adjusting Volumes and EQ) ----------

    fun setEnvMode(t: EnvType) { _envMode.value = t }

    private fun editEnvelope(clipId: String, type: EnvType, f: (List<EnvPoint>) -> List<EnvPoint>) {
        val placed = _placed.value.firstOrNull { it.clip.id == clipId } ?: return
        val current = placed.clip.envelope(type) ?: placed.autoVolumePoints()
        val next = f(current).sortedBy { it.beat }
        updateProject { p ->
            p.copy(clips = p.clips.map { if (it.id == clipId) it.withEnvelope(type, next) else it })
        }
    }

    /** Neuen Punkt einfügen; liefert seinen Index. */
    fun addPoint(clipId: String, type: EnvType, beat: Double, value: Float): Int {
        val pt = EnvPoint(beat, value.coerceIn(0f, 1f))
        var index = 0
        editEnvelope(clipId, type) { list ->
            val out = (list + pt).sortedBy { it.beat }
            index = out.indexOf(pt)
            out
        }
        return index
    }

    /** Punkt verschieben – bleibt zwischen seinen Nachbarn. */
    fun movePoint(clipId: String, type: EnvType, index: Int, beat: Double, value: Float) =
        editEnvelope(clipId, type) { list ->
            if (index !in list.indices) return@editEnvelope list
            val lo = if (index > 0) list[index - 1].beat else 0.0
            val placed = _placed.value.firstOrNull { it.clip.id == clipId }
            val hiLimit = placed?.clip?.lengthBeats ?: Double.MAX_VALUE
            val hi = if (index < list.size - 1) list[index + 1].beat else hiLimit
            list.toMutableList().also {
                it[index] = EnvPoint(beat.coerceIn(lo, hi), value.coerceIn(0f, 1f))
            }
        }

    fun removePoint(clipId: String, type: EnvType, index: Int) =
        editEnvelope(clipId, type) { list -> if (index in list.indices) list.filterIndexed { i, _ -> i != index } else list }

    /** Hüllkurve zurücksetzen (Lautstärke → automatische Überblendung, EQ → neutral). */
    fun resetEnvelope(clipId: String, type: EnvType?) = updateProject { p ->
        p.copy(clips = p.clips.map { c ->
            if (c.id != clipId) c
            else if (type == null) c.copy(volume = null, treble = emptyList(), mid = emptyList(), bass = emptyList())
            else c.withEnvelope(type, null)
        })
    }

    fun setLane(lane: Int, type: EnvType, db: Float) = updateProject { p ->
        val lanes = List(maxOf(p.lanes.size, lane + 1)) { p.lane(it) }.toMutableList()
        lanes[lane] = lanes[lane].with(type, db)
        p.copy(lanes = lanes)
    }

    // ---------- Timeline-Bearbeitung (T04: Editing Your Mix on the Timeline) ----------

    fun info(msg: String) { _message.value = msg }

    private fun editClip(id: String, f: (Clip) -> Clip) = updateProject { p ->
        p.copy(clips = p.clips.map { if (it.id == id) f(it) else it })
    }

    /** Überblendung zum vorherigen Song (= Song nach links/rechts schieben). */
    fun setOverlap(id: String, beats: Double) = editClip(id) { it.copy(overlapBeats = beats.coerceAtLeast(0.0)) }

    /** Vorne kürzen: Inhalt beginnt später, das Ende bleibt; die Überblendung wandert mit. */
    fun trimStart(id: String, in0: Double, len0: Double, overlap0: Double?, delta: Double) = editClip(id) { c ->
        val end = in0 + len0
        val newIn = (in0 + delta).coerceIn(0.0, end - MIN_CLIP_BEATS)
        val d = newIn - in0
        c.copy(
            inBeat = newIn,
            lengthBeats = end - newIn,
            overlapBeats = overlap0?.let { (it - d).coerceAtLeast(0.0) } ?: c.overlapBeats,
        )
    }

    /** Hinten kürzen oder verlängern (bis zum Song-Ende). */
    fun setLength(id: String, len: Double) = editClip(id) { c ->
        val max = libMap()[c.trackId]?.let { floor(it.beats - c.inBeat) } ?: c.lengthBeats
        c.copy(lengthBeats = len.coerceIn(MIN_CLIP_BEATS, max.coerceAtLeast(MIN_CLIP_BEATS)))
    }

    // ---------- Analyse & Auto-Mix ----------

    private val analysisMutex = Mutex()

    /** Analysiert einen Song (blockierend, im Hintergrund-Thread aufrufen). */
    private fun analyzeBlocking(t: LibraryTrack, onProgress: (Float) -> Unit = {}): LibraryTrack {
        val pcm = store.pcm(t.id) ?: return t
        val frames = minOf(t.totalFrames, pcm.capacity() / 2L)
        val r = Analyzer.analyze(pcm, frames, t.bpm, t.firstBeatFrame, onProgress)
        return t.copy(
            analysisVersion = ANALYSIS_VERSION,
            camelot = r.camelot,
            keyName = r.keyName,
            loudnessDb = r.loudnessDb,
            brightness = r.brightness,
            barEnergy = r.barEnergy,
            sections = r.sections,
        )
    }

    private fun replaceTrack(t: LibraryTrack) {
        _library.value = Library(_library.value.tracks.map { if (it.id == t.id) t else it })
        store.saveLibrary(_library.value)
    }

    /** Stellt sicher, dass alle Songs analysiert sind (für Auto-Mix, Tonart-Spalte, Abschnitte). */
    private suspend fun ensureAnalyzed(tracks: List<LibraryTrack>, showDialog: Boolean) {
        val todo = tracks.filter { !it.analyzed }
        if (todo.isEmpty()) return
        analysisMutex.withLock {
            todo.forEachIndexed { i, t0 ->
                val current = libMap()[t0.id] ?: return@forEachIndexed
                if (current.analyzed && t0.analysisVersion != 0) return@forEachIndexed
                if (showDialog) _import.value = ImportState("Analysiere „${current.title}“", i + 1, todo.size, 0f)
                val done = withContext(Dispatchers.Default) {
                    runCatching {
                        analyzeBlocking(current) { pr ->
                            if (showDialog) _import.value = ImportState("Analysiere „${current.title}“", i + 1, todo.size, pr)
                        }
                    }.getOrNull()
                }
                if (done != null) replaceTrack(done)
            }
            if (showDialog) _import.value = null
        }
        rebuild(save = false)
    }

    fun reanalyze(trackId: String) {
        val t = libMap()[trackId] ?: return
        viewModelScope.launch { ensureAnalyzed(listOf(t.copy(analysisVersion = 0)), showDialog = true) }
    }

    /** Erstellt automatisch einen Mix (Reihenfolge, Schnitte, Überblendungen). */
    fun autoMix(opt: AutoMix.Options, fromPlaylist: Boolean) {
        if (_import.value != null) return
        viewModelScope.launch {
            val source = if (fromPlaylist) _placed.value.map { it.track }.distinctBy { it.id } else _library.value.tracks
            if (source.size < 2) {
                _message.value = "Für einen Auto-Mix werden mindestens zwei Songs gebraucht."
                return@launch
            }
            ensureAnalyzed(source, showDialog = true)
            val lib = libMap()
            val tracks = source.mapNotNull { lib[it.id] }
            val clips = withContext(Dispatchers.Default) {
                AutoMix.build(AutoMix.order(tracks, opt), opt)
            }
            stop()
            _selected.value = null
            val before = _project.value
            if (before.clips.isNotEmpty()) {
                withContext(Dispatchers.IO) { runCatching { store.saveProjectAs(before.copy(name = "Vor Auto-Mix")) } }
            }
            _project.value = before.copy(name = "Auto-Mix", clips = clips, tempoMode = TempoMode.FOLLOW, tempo = null)
            rebuild()
            _message.value = if (before.clips.isNotEmpty())
                "Auto-Mix mit ${clips.size} Songs erstellt – der vorherige Mix liegt unter „Vor Auto-Mix“."
            else "Auto-Mix mit ${clips.size} Songs erstellt."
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
        player.seek(plan.frameAt(b))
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
                if (plan != null) _position.value = plan.beatAtFrame(player.positionFrames)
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
        const val MIN_CLIP_BEATS = 8.0
    }
}
