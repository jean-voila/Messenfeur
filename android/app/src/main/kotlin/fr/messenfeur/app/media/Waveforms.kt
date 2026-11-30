package fr.messenfeur.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import fr.messenfeur.core.Messenfeur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Measures the waveform of a voice message: the audio is decoded on the device and its loudness
 * is averaged into [BARS] levels from 0 to 255. Encrypted media is read from memory through the
 * core; nothing is written to disk.
 */
object Waveforms {
    const val BARS = 48

    // Decoding is short but uses a codec each: two at a time are enough for a scrolling list.
    private val decoders = Semaphore(2)
    private val failed = ConcurrentHashMap.newKeySet<String>()

    suspend fun measure(context: Context, source: String, messenfeur: Messenfeur?): ByteArray? {
        if (source in failed) return null
        return withContext(Dispatchers.Default) {
            decoders.withPermit {
                runCatching { decode(context, source, messenfeur) }.getOrNull()
            }
        }.also { if (it == null) failed += source }
    }

    private fun decode(context: Context, source: String, messenfeur: Messenfeur?): ByteArray? {
        val extractor = MediaExtractor()
        try {
            when {
                CoreMedia.handles(source) -> {
                    val bytes = messenfeur?.loadMediaBlocking(source) ?: return null
                    extractor.setDataSource(ByteArraySource(bytes))
                }
                source.startsWith("http://") || source.startsWith("https://") -> extractor.setDataSource(source, emptyMap())
                else -> extractor.setDataSource(context, Uri.parse(source), null)
            }
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (duration <= 0L) return null
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            val sums = DoubleArray(BARS)
            val counts = LongArray(BARS)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                while (!outputDone) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val buffer = codec.getInputBuffer(index)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        index >= 0 -> {
                            val buffer = codec.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val samples = buffer.asShortBuffer()
                            val frames = samples.remaining() / max(channels, 1)
                            for (frame in 0 until frames) {
                                val time = info.presentationTimeUs + frame * 1_000_000L / max(rate, 1)
                                val bar = min(BARS - 1, (time * BARS / duration).toInt()).coerceAtLeast(0)
                                // Every channel counts; voice messages are usually mono.
                                var frameSum = 0.0
                                repeat(channels) {
                                    val sample = samples.get() / 32768.0
                                    frameSum += sample * sample
                                }
                                sums[bar] += frameSum / channels
                                counts[bar]++
                            }
                            codec.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            return levels(sums, counts)
        } finally {
            extractor.release()
        }
    }

    /** Root mean square per bar, scaled so the loudest bar is full height. */
    internal fun levels(sums: DoubleArray, counts: LongArray): ByteArray {
        val rms = DoubleArray(sums.size) { if (counts[it] > 0) sqrt(sums[it] / counts[it]) else 0.0 }
        val loudest = rms.maxOrNull()?.takeIf { it > 0.0 } ?: return ByteArray(sums.size)
        return ByteArray(sums.size) { bar ->
            // A square root lifts quiet syllables so speech reads as speech, not as a few peaks.
            (sqrt(rms[bar] / loudest) * 255).toInt().coerceIn(0, 255).toByte()
        }
    }

    private class ByteArraySource(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = min(size.toLong(), bytes.size - position).toInt()
            System.arraycopy(bytes, position.toInt(), buffer, offset, count)
            return count
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() = Unit
    }
}
