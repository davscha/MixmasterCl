package de.davscha.mixmastercl.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import de.davscha.mixmastercl.model.SAMPLE_RATE
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Spielt einen [MixPlan] über AudioTrack ab. */
class MixPlayer {

    @Volatile var plan: MixPlan? = null
    @Volatile private var running = false
    @Volatile private var startFrame = 0L
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var pausedAt = 0L

    val isPlaying: Boolean get() = running
    @Volatile var levelL = 0f
        private set
    @Volatile var levelR = 0f
        private set

    /** Aktuelle Abspielposition in Master-Frames. */
    val positionFrames: Long
        get() {
            val t = track ?: return pausedAt
            if (!running) return pausedAt
            val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            return startFrame + head
        }

    fun play() {
        if (running) return
        val p = plan ?: return
        // Reste eines natürlich beendeten Durchlaufs aufräumen
        thread?.join(500); thread = null
        track?.let { runCatching { it.stop() }; it.release() }; track = null
        if (pausedAt >= p.totalFrames) pausedAt = 0
        startFrame = pausedAt
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuf, BLOCK * 4 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        running = true
        t.play()
        val th = Thread({ loop(t) }, "MixPlayer")
        th.priority = Thread.MAX_PRIORITY
        thread = th
        th.start()
    }

    private fun loop(t: AudioTrack) {
        try {
            loopInner(t)
        } catch (e: Throwable) {
            android.util.Log.e("MixPlayer", "Wiedergabe abgebrochen", e)
            running = false
        }
    }

    private fun loopInner(t: AudioTrack) {
        val engine = MixEngine()
        val out = ShortArray(BLOCK * 2)
        var renderPos = startFrame
        while (running) {
            val p = plan ?: break
            if (renderPos >= p.totalFrames) {
                // Ende erreicht: Puffer auslaufen lassen
                val written = renderPos - startFrame
                while (running && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < written) {
                    Thread.sleep(20)
                }
                running = false
                pausedAt = 0
                break
            }
            engine.render(p, renderPos, BLOCK, out)
            var pl = 0; var pr = 0
            for (i in 0 until BLOCK) {
                pl = maxOf(pl, kotlin.math.abs(out[i * 2].toInt()))
                pr = maxOf(pr, kotlin.math.abs(out[i * 2 + 1].toInt()))
            }
            // Pegel mit Abfallzeit
            levelL = maxOf(pl / 32768f, levelL * 0.85f)
            levelR = maxOf(pr / 32768f, levelR * 0.85f)
            t.write(out, 0, out.size)
            renderPos += BLOCK
        }
    }

    fun pause() {
        if (!running) return
        pausedAt = positionFrames
        stopTrack()
    }

    fun stop() {
        stopTrack()
        pausedAt = 0
    }

    fun seek(frame: Long) {
        val wasPlaying = running
        stopTrack()
        pausedAt = frame.coerceAtLeast(0)
        if (wasPlaying) play()
    }

    private fun stopTrack() {
        running = false
        val th = thread
        track?.let { runCatching { it.pause(); it.flush() } } // löst ein blockierendes write()
        th?.join(1500)
        thread = null
        track?.let { runCatching { it.stop() }; runCatching { it.release() } }
        track = null
    }

    fun release() = stopTrack()

    companion object {
        const val BLOCK = 1024

        /** Schreibt den kompletten Mix als WAV-Datei (16 Bit, 44,1 kHz, Stereo). */
        fun exportWav(plan: MixPlan, os: OutputStream, onProgress: (Float) -> Unit) {
            val total = plan.totalFrames
            val dataBytes = total * 4
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray()); header.putInt((36 + dataBytes).toInt())
            header.put("WAVE".toByteArray()); header.put("fmt ".toByteArray())
            header.putInt(16); header.putShort(1); header.putShort(2)
            header.putInt(SAMPLE_RATE); header.putInt(SAMPLE_RATE * 4)
            header.putShort(4); header.putShort(16)
            header.put("data".toByteArray()); header.putInt(dataBytes.toInt())
            os.write(header.array())

            val engine = MixEngine()
            val out = ShortArray(BLOCK * 2)
            val bytes = ByteBuffer.allocate(BLOCK * 4).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 0L
            while (pos < total) {
                val n = minOf(BLOCK.toLong(), total - pos).toInt()
                engine.render(plan, pos, n, out)
                bytes.clear()
                for (i in 0 until n * 2) bytes.putShort(out[i])
                os.write(bytes.array(), 0, n * 4)
                pos += n
                if ((pos / BLOCK) % 200 == 0L) onProgress(pos.toFloat() / total)
            }
            os.flush()
        }
    }
}
