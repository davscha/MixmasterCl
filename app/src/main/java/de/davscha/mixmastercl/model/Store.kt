package de.davscha.mixmastercl.model

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel

/** Speichert Bibliothek, Projekte und die dekodierten PCM-Daten im App-Speicher. */
class Store(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val root = context.filesDir
    val tracksDir = File(root, "tracks").apply { mkdirs() }
    private val projectsDir = File(root, "projects").apply { mkdirs() }
    private val libraryFile = File(root, "library.json")
    private val currentFile = File(root, "current_project.json")

    private val pcmCache = HashMap<String, ShortBuffer>()
    private val peakCache = HashMap<String, ByteArray>()

    fun pcmFile(id: String) = File(tracksDir, "$id.pcm")
    fun peakFile(id: String) = File(tracksDir, "$id.peaks")

    fun loadLibrary(): Library = runCatching {
        json.decodeFromString(Library.serializer(), libraryFile.readText())
    }.getOrDefault(Library())

    fun saveLibrary(lib: Library) = libraryFile.writeText(json.encodeToString(Library.serializer(), lib))

    fun loadCurrent(): Project = runCatching {
        json.decodeFromString(Project.serializer(), currentFile.readText())
    }.getOrDefault(Project())

    fun saveCurrent(p: Project) = currentFile.writeText(json.encodeToString(Project.serializer(), p))

    fun listProjects(): List<String> =
        projectsDir.listFiles { f -> f.extension == "json" }?.map { it.nameWithoutExtension }?.sorted() ?: emptyList()

    fun saveProjectAs(p: Project) {
        val safe = p.name.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").ifBlank { "Mix" }
        File(projectsDir, "$safe.json").writeText(json.encodeToString(Project.serializer(), p))
    }

    fun loadProject(name: String): Project? = runCatching {
        json.decodeFromString(Project.serializer(), File(projectsDir, "$name.json").readText())
    }.getOrNull()

    fun deleteProject(name: String) { File(projectsDir, "$name.json").delete() }

    @Synchronized
    fun pcm(id: String): ShortBuffer? = pcmCache[id] ?: run {
        val f = pcmFile(id)
        if (!f.exists()) return null
        RandomAccessFile(f, "r").use { raf ->
            val mapped = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
            mapped.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        }.also { pcmCache[id] = it }
    }

    @Synchronized
    fun peaks(id: String): ByteArray? = peakCache[id] ?: run {
        val f = peakFile(id)
        if (!f.exists()) return null
        f.readBytes().also { peakCache[id] = it }
    }

    @Synchronized
    fun putPeaks(id: String, data: ByteArray) {
        peakFile(id).writeBytes(data)
        peakCache[id] = data
    }

    @Synchronized
    fun deleteTrackFiles(id: String) {
        pcmCache.remove(id); peakCache.remove(id)
        pcmFile(id).delete(); peakFile(id).delete()
    }

    /** Titel und Interpret aus den Metadaten lesen, sonst Dateiname. */
    fun readTags(uri: Uri): Pair<String, String> {
        var title: String? = null
        var artist: String? = null
        runCatching {
            val r = MediaMetadataRetriever()
            r.setDataSource(context, uri)
            title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            r.release()
        }
        if (title.isNullOrBlank()) {
            title = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()?.substringBeforeLast('.') ?: "Unbekannt"
        }
        return title!! to (artist ?: "")
    }
}
