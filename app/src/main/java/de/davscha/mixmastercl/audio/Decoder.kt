package de.davscha.mixmastercl.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import de.davscha.mixmastercl.model.SAMPLE_RATE
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/**
 * Dekodiert eine Audiodatei (MP3, AAC, FLAC, OGG, WAV …) in eine rohe PCM-Datei
 * (16 Bit, Stereo, 44,1 kHz, Little Endian) und sammelt dabei Daten für
 * Wellenform und Tempo-Analyse.
 */
class Decoder {

    class Result(
        val totalFrames: Long,
        /** Spitzenwert je [PEAK_HOP] Frames, 0..255 */
        val peaks: ByteArray,
        /** Onset-Stärke je [ONSET_HOP] Frames */
        val onset: FloatArray,
    )

    fun decode(
        context: Context,
        uri: Uri,
        pcmOut: File,
        onProgress: (Float) -> Unit,
    ): Result {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        var trackIndex = -1
        var inFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                trackIndex = i; inFormat = f; break
            }
        }
        require(trackIndex >= 0 && inFormat != null) { "Keine Audiospur gefunden" }
        extractor.selectTrack(trackIndex)
        val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
        val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION))
            inFormat.getLong(MediaFormat.KEY_DURATION) else 0L

        var srcRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(inFormat, null, null, 0)
        codec.start()

        val out = BufferedOutputStream(FileOutputStream(pcmOut), 1 shl 16)
        val sink = Sink(out)
        val resampler = Resampler()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var scratchL = FloatArray(0)
        var scratchR = FloatArray(0)

        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val buf = codec.getOutputBuffer(outIdx)!!
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            buf.order(ByteOrder.nativeOrder())
                            val bytesPerSample = if (floatPcm) 4 else 2
                            val frames = info.size / (bytesPerSample * channels)
                            if (scratchL.size < frames) {
                                scratchL = FloatArray(frames); scratchR = FloatArray(frames)
                            }
                            readFrames(buf, frames, channels, floatPcm, scratchL, scratchR)
                            resampler.process(scratchL, scratchR, frames, srcRate.toDouble(), sink)
                            if (durationUs > 0) {
                                onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            out.flush(); out.close()
            codec.stop(); codec.release()
            extractor.release()
        }
        sink.finish()
        return Result(sink.frames, sink.peaks(), sink.onset())
    }

    private fun readFrames(
        buf: ByteBuffer, frames: Int, channels: Int, isFloat: Boolean,
        l: FloatArray, r: FloatArray,
    ) {
        if (isFloat) {
            val fb = buf.asFloatBuffer()
            for (i in 0 until frames) {
                val a = fb.get(i * channels)
                l[i] = a
                r[i] = if (channels > 1) fb.get(i * channels + 1) else a
            }
        } else {
            val sb = buf.asShortBuffer()
            for (i in 0 until frames) {
                val a = sb.get(i * channels) / 32768f
                l[i] = a
                r[i] = if (channels > 1) sb.get(i * channels + 1) / 32768f else a
            }
        }
    }

    /** Lineares Resampling auf 44,1 kHz – einfach, aber für DJ-Zwecke ausreichend. */
    private class Resampler {
        private var pos = 0.0 // Position relativ zum aktuellen Block (kann negativ sein = letzter Frame des Vorblocks)
        private var lastL = 0f
        private var lastR = 0f
        private var hasLast = false

        fun process(l: FloatArray, r: FloatArray, n: Int, srcRate: Double, sink: Sink) {
            if (n == 0) return
            if (srcRate.toInt() == SAMPLE_RATE) {
                for (i in 0 until n) sink.put(l[i], r[i])
                return
            }
            val step = srcRate / SAMPLE_RATE
            if (!hasLast) { lastL = l[0]; lastR = r[0]; hasLast = true; pos = 0.0 }
            // Index -1 steht für den letzten Frame des vorherigen Blocks
            while (pos < n - 1) {
                val i0 = kotlin.math.floor(pos).toInt()
                val frac = (pos - i0).toFloat()
                val aL: Float; val aR: Float
                if (i0 < 0) { aL = lastL; aR = lastR } else { aL = l[i0]; aR = r[i0] }
                val bL = l[i0 + 1]; val bR = r[i0 + 1]
                sink.put(aL + (bL - aL) * frac, aR + (bR - aR) * frac)
                pos += step
            }
            lastL = l[n - 1]; lastR = r[n - 1]
            pos -= n // nächster Block: Frame n-1 wird zu Index -1
        }
    }

    /** Schreibt PCM und sammelt Spitzenwerte + Onset-Hüllkurve. */
    private class Sink(private val out: BufferedOutputStream) {
        var frames = 0L
        private val bytes = ByteArray(4)

        private val peakList = ByteArrayBuilder()
        private var peakMax = 0f
        private var peakCount = 0

        private val onsetList = FloatArrayBuilder()
        private var lowState = 0f
        private var prevMono = 0f
        private var eLow = 0f
        private var eHigh = 0f
        private var hopCount = 0
        private var prevLogLow = 0f
        private var prevLogHigh = 0f

        fun put(l: Float, r: Float) {
            val sl = (l.coerceIn(-1f, 1f) * 32767f).toInt()
            val sr = (r.coerceIn(-1f, 1f) * 32767f).toInt()
            bytes[0] = sl.toByte(); bytes[1] = (sl shr 8).toByte()
            bytes[2] = sr.toByte(); bytes[3] = (sr shr 8).toByte()
            out.write(bytes, 0, 4)
            frames++

            val m = (l + r) * 0.5f
            peakMax = max(peakMax, max(abs(l), abs(r)))
            if (++peakCount == PEAK_HOP) {
                peakList.add((peakMax.coerceIn(0f, 1f) * 255f).toInt().toByte())
                peakMax = 0f; peakCount = 0
            }

            // zwei Bänder: Tiefpass (Kick) und Differenz (Snare/HiHat)
            lowState += 0.02f * (m - lowState)
            val high = m - prevMono
            prevMono = m
            eLow += lowState * lowState
            eHigh += high * high
            if (++hopCount == ONSET_HOP) {
                val logLow = ln(1e-6f + eLow)
                val logHigh = ln(1e-6f + eHigh)
                val o = max(0f, logLow - prevLogLow) + max(0f, logHigh - prevLogHigh)
                onsetList.add(o)
                prevLogLow = logLow; prevLogHigh = logHigh
                eLow = 0f; eHigh = 0f; hopCount = 0
            }
        }

        fun finish() {
            if (peakCount > 0) peakList.add((peakMax.coerceIn(0f, 1f) * 255f).toInt().toByte())
        }

        fun peaks() = peakList.toArray()
        fun onset() = onsetList.toArray()
    }

    companion object {
        const val PEAK_HOP = 512
        const val ONSET_HOP = 256
    }
}

internal class ByteArrayBuilder {
    private var data = ByteArray(1 shl 14)
    private var size = 0
    fun add(b: Byte) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = b
    }
    fun toArray(): ByteArray = data.copyOf(size)
}

internal class FloatArrayBuilder {
    private var data = FloatArray(1 shl 14)
    private var size = 0
    fun add(f: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = f
    }
    fun toArray(): FloatArray = data.copyOf(size)
}
