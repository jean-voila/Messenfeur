package fr.messenfeur.app.ui.conversation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.core.ffi.OutgoingMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Why a picked file cannot be sent. */
class MediaRejected(val tooLarge: Boolean) : Exception()

/**
 * Reads a photo or video the person picked, ready to send. Photos are re-encoded as JPEG at
 * most [MAX_PHOTO_SIDE] pixels wide: smaller to send, and without their EXIF data (place,
 * device). GIFs and videos are sent as they are.
 */
object OutgoingMediaReader {
    private const val MAX_PHOTO_SIDE = 2048
    private const val MAX_BYTES = 100L * 1024 * 1024

    suspend fun read(context: Context, uri: Uri): OutgoingMedia = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: throw MediaRejected(tooLarge = false)
        val (name, size) = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) to cursor.getLong(1) else null to 0L }
            ?: (null to 0L)
        if (size > MAX_BYTES) throw MediaRejected(tooLarge = true)
        when {
            mime.startsWith("image/") && mime != "image/gif" -> photo(context, uri, name)
            mime == "image/gif" || mime.startsWith("video/") -> {
                val data = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw MediaRejected(tooLarge = false)
                if (data.size > MAX_BYTES) throw MediaRejected(tooLarge = true)
                val (width, height, duration) = if (mime.startsWith("video/")) videoInfo(context, uri) else Triple(null, null, null)
                fr.messenfeur.app.media.OutgoingPreviews.put(
                    uri.toString(),
                    if (mime.startsWith("video/")) videoStill(context, uri) else data.takeIf { it.size <= 8 * 1024 * 1024 },
                )
                OutgoingMedia(
                    kind = if (mime == "image/gif") ContentKind.GIF else ContentKind.VIDEO,
                    mimeType = mime,
                    fileName = name,
                    data = data,
                    width = width,
                    height = height,
                    durationMs = duration,
                    waveform = emptyList(),
                    localUri = uri.toString(),
                )
            }
            else -> throw MediaRejected(tooLarge = false)
        }
    }

    private fun photo(context: Context, uri: Uri, name: String?): OutgoingMedia {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = runCatching {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > MAX_PHOTO_SIDE) {
                    val scale = MAX_PHOTO_SIDE.toFloat() / longest
                    decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrElse { throw MediaRejected(tooLarge = false) }
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray()
        }
        val result = OutgoingMedia(
            kind = ContentKind.PHOTO,
            mimeType = "image/jpeg",
            fileName = name?.substringBeforeLast('.')?.plus(".jpg"),
            data = bytes,
            width = bitmap.width.toUInt(),
            height = bitmap.height.toUInt(),
            durationMs = null,
            waveform = emptyList(),
            localUri = uri.toString(),
        )
        bitmap.recycle()
        fr.messenfeur.app.media.OutgoingPreviews.put(result.localUri, bytes)
        return result
    }

    /** A still of the video's first frame, for the bubble while it uploads. */
    private fun videoStill(context: Context, uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val frame = retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720) ?: return null
            ByteArrayOutputStream().use { out ->
                frame.compress(Bitmap.CompressFormat.JPEG, 85, out)
                frame.recycle()
                out.toByteArray()
            }
        } catch (_: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun videoInfo(context: Context, uri: Uri): Triple<UInt?, UInt?, ULong?> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toUIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toUIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toULongOrNull()
            if (rotation == 90 || rotation == 270) Triple(height, width, duration) else Triple(width, height, duration)
        } catch (_: RuntimeException) {
            Triple(null, null, null)
        } finally {
            retriever.release()
        }
    }
}

/** Records AAC into a private anonymous file. A draft stays in memory after recording. */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var output: RandomAccessFile? = null
    private var startedAt = 0L
    private val levels = mutableListOf<Float>()
    private var opus = false
    // Opus recordings: samples encoded and put in Ogg by Messenfeur, the same on every phone.
    private var capture: fr.messenfeur.app.media.OpusCapture? = null

    val elapsedMs: Long get() = if (recorder == null && capture == null) 0 else SystemClock.elapsedRealtime() - startedAt

    /**
     * Starts recording. [opus] records Opus in Ogg, the only voice format Telegram and
     * WhatsApp play everywhere; otherwise AAC in MPEG-4, as Signal and Instagram send.
     */
    fun start(opus: Boolean = false) {
        this.opus = opus
        if (opus) {
            val started = fr.messenfeur.app.media.OpusCapture.start(context)
            if (started != null) {
                capture = started
                startedAt = SystemClock.elapsedRealtime()
                levels.clear()
                return
            }
            // No Opus encoder on this phone: the system recorder's Ogg is the fallback.
        }
        val file = File.createTempFile("voice-", if (opus) ".ogg" else ".m4a", context.noBackupFilesDir)
        val target = try {
            RandomAccessFile(file, "rw")
        } finally {
            file.delete()
        }
        if (file.exists()) {
            target.close()
            throw IOException("Cannot unlink voice recording file")
        }
        var created: MediaRecorder? = null
        try {
            created = newRecorder()
            created.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                if (opus) {
                    setOutputFormat(MediaRecorder.OutputFormat.OGG)
                    setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                    setAudioSamplingRate(48_000)
                    setAudioEncodingBitRate(32_000)
                } else {
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(44_100)
                    setAudioEncodingBitRate(64_000)
                }
                setAudioChannels(1)
                setOutputFile(target.fd)
                prepare()
                start()
            }
        } catch (error: Exception) {
            created?.release()
            target.close()
            throw error
        }
        output = target
        recorder = created
        startedAt = SystemClock.elapsedRealtime()
        levels.clear()
    }

    private fun newRecorder(): MediaRecorder =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) MediaRecorder(context)
        else @Suppress("DEPRECATION") MediaRecorder()

    /** Called about ten times a second while recording, for the waveform. */
    fun sampleLevel(): Float {
        val level = capture?.takePeak() ?: ((recorder?.maxAmplitude ?: 0) / 32_767f).coerceIn(0f, 1f)
        levels += level
        return level
    }

    fun stop(): OutgoingMedia? {
        val duration = elapsedMs
        capture?.let { active ->
            capture = null
            val data = active.stop() ?: return null
            if (duration < 350) return null
            return voice(data, duration)
        }
        val target = output ?: return null
        output = null
        return target.use {
            val stopped = finishRecorder()
            if (!stopped || duration < 350) return null
            val data = ByteArray(Math.toIntExact(target.length()))
            target.seek(0)
            target.readFully(data)
            voice(data, duration)
        }
    }

    private fun voice(data: ByteArray, duration: Long) = OutgoingMedia(
        kind = ContentKind.VOICE,
        mimeType = if (opus) "audio/ogg" else "audio/mp4",
        fileName = if (opus) "voice.ogg" else "voice.m4a",
        data = data,
        width = null,
        height = null,
        durationMs = duration.toULong(),
        waveform = levels.toList(),
        localUri = null,
    )

    fun cancel() {
        capture?.let { active ->
            capture = null
            active.cancel()
        }
        val target = output
        output = null
        try {
            finishRecorder()
        } finally {
            target?.close()
        }
    }

    private fun finishRecorder(): Boolean {
        val active = recorder ?: return false
        recorder = null
        return try {
            runCatching { active.stop() }.isSuccess
        } finally {
            active.release()
        }
    }
}
