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
        return result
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

/**
 * Records a voice message as AAC in MP4, the format Instagram's app sends. The recording
 * lives in a private file only while it is being made; [stop] reads it and deletes it.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private val levels = mutableListOf<Float>()

    val elapsedMs: Long get() = if (recorder == null) 0 else SystemClock.elapsedRealtime() - startedAt

    fun start() {
        val target = File(context.noBackupFilesDir, "voice-${System.nanoTime()}.m4a")
        val created = newRecorder().apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(44_100)
            setAudioChannels(1)
            setAudioEncodingBitRate(64_000)
            setOutputFile(target)
            prepare()
            start()
        }
        file = target
        recorder = created
        startedAt = SystemClock.elapsedRealtime()
        levels.clear()
    }

    private fun newRecorder(): MediaRecorder =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) MediaRecorder(context)
        else @Suppress("DEPRECATION") MediaRecorder()

    /** Called about ten times a second while recording, for the waveform. */
    fun sampleLevel(): Float {
        val level = (recorder?.maxAmplitude ?: 0) / 32_767f
        levels += level.coerceIn(0f, 1f)
        return level
    }

    /** Ends the recording and returns it, or `null` when it is too short to keep. */
    fun stop(): OutgoingMedia? {
        val duration = elapsedMs
        val target = file
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        file = null
        if (target == null) return null
        return try {
            if (duration < 700) null else OutgoingMedia(
                kind = ContentKind.VOICE,
                mimeType = "audio/mp4",
                fileName = "voice.m4a",
                data = target.readBytes(),
                width = null,
                height = null,
                durationMs = duration.toULong(),
                waveform = levels.toList(),
                localUri = null,
            )
        } finally {
            target.delete()
        }
    }

    fun cancel() {
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        file?.delete()
        file = null
    }
}
