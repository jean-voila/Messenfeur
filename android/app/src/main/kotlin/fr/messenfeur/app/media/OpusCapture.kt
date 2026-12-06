package fr.messenfeur.app.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import kotlin.math.abs

/**
 * Records the microphone as Opus in Ogg, for WhatsApp and Telegram voice messages: the samples
 * come from [AudioRecord], Android's own Opus encoder compresses them, and [OggOpusWriter] makes
 * the file. Mono, 48 kHz, 32 kbit/s, 20 ms frames, as the services' apps send.
 */
class OpusCapture private constructor(
    private val record: AudioRecord,
    private val encoder: MediaCodec,
) {
    private val writer = OggOpusWriter()
    private val info = MediaCodec.BufferInfo()
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var peak = 0
    @Volatile private var failure: Throwable? = null
    private var samplesQueued = 0L
    private var headersWritten = false
    private var preSkip: Int? = null

    /** The loudest sample since the last call, from 0 to 1. */
    fun takePeak(): Float {
        val value = peak
        peak = 0
        return (value / 32_767f).coerceIn(0f, 1f)
    }

    private fun start() {
        encoder.start()
        record.startRecording()
        running = true
        thread = Thread({ loop() }, "Messenfeur voice").apply { start() }
    }

    private fun loop() {
        val frame = ShortArray(FRAME_SAMPLES)
        try {
            while (running) {
                val read = record.read(frame, 0, frame.size)
                if (read <= 0) continue
                var loudest = peak
                for (index in 0 until read) loudest = maxOf(loudest, abs(frame[index].toInt()))
                peak = loudest
                queue(frame, read, last = false)
                drain(wait = false)
            }
            queue(frame, 0, last = true)
            drain(wait = true)
        } catch (error: Throwable) {
            failure = error
        }
    }

    private fun queue(samples: ShortArray, count: Int, last: Boolean) {
        val index = encoder.dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) return
        val buffer = encoder.getInputBuffer(index) ?: return
        buffer.clear()
        val writable = minOf(count, buffer.remaining() / 2)
        for (sample in 0 until writable) buffer.putShort(samples[sample])
        val time = samplesQueued * 1_000_000L / SAMPLE_RATE
        samplesQueued += writable
        encoder.queueInputBuffer(index, 0, writable * 2, time, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
    }

    private fun drain(wait: Boolean) {
        while (true) {
            val index = encoder.dequeueOutputBuffer(info, if (wait) TIMEOUT_US * 20 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (wait) continue else return
                index < 0 -> continue // Format or buffer changes.
                else -> {
                    val buffer = encoder.getOutputBuffer(index)
                    val bytes = ByteArray(info.size)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.get(bytes)
                    }
                    val flags = info.flags
                    encoder.releaseOutputBuffer(index, false)
                    if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        preSkip = OggOpusWriter.preSkipFrom(bytes) ?: preSkip
                    } else if (bytes.isNotEmpty()) {
                        if (!headersWritten) {
                            writer.start(preSkip ?: OggOpusWriter.DEFAULT_PRE_SKIP)
                            headersWritten = true
                        }
                        writer.write(bytes)
                    }
                    if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /** Stops and returns the Ogg file, or null when nothing usable was recorded. */
    fun stop(): ByteArray? {
        running = false
        thread?.join(STOP_TIMEOUT_MS)
        release()
        if (failure != null || !headersWritten || !writer.hasAudio) return null
        return writer.finish()
    }

    fun cancel() {
        running = false
        thread?.join(STOP_TIMEOUT_MS)
        release()
    }

    private fun release() {
        runCatching { record.stop() }
        record.release()
        runCatching { encoder.stop() }
        encoder.release()
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
        private const val FRAME_SAMPLES = 960
        private const val BIT_RATE = 32_000
        private const val TIMEOUT_US = 10_000L
        private const val STOP_TIMEOUT_MS = 3_000L

        /** Starts recording, or returns null when the phone has no Opus encoder. */
        fun start(context: Context): OpusCapture? {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException("No microphone permission")
            }
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_SAMPLES * 2)
            }
            // Android's own software encoder first: the same on every phone.
            val names = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder && it.supportedTypes.any { type -> type.equals(MediaFormat.MIMETYPE_AUDIO_OPUS, ignoreCase = true) } }
                .sortedByDescending { it.name.startsWith("c2.android.") }
                .map { it.name }
            val encoder = names.firstNotNullOfOrNull { name ->
                runCatching { MediaCodec.createByCodecName(name).also { it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } }.getOrNull()
            } ?: return null
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, FRAME_SAMPLES * 2 * 8),
                ).also { check(it.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" } }
            } catch (error: Exception) {
                encoder.release()
                throw error
            }
            return try {
                OpusCapture(record, encoder).also { it.start() }
            } catch (error: Exception) {
                record.release()
                encoder.release()
                throw error
            }
        }
    }
}
