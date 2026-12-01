package fr.messenfeur.app.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import android.content.Context
import coil3.ImageLoader
import coil3.decode.DataSource as CoilDataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import fr.messenfeur.core.Messenfeur
import okio.Buffer
import okio.FileSystem
import kotlin.math.min

/**
 * Media a service only hands out encrypted (Signal attachments and profile pictures) are
 * fetched and decrypted by the core, then kept in memory: nothing is written to disk.
 */
object CoreMedia {
    private val schemes = setOf("signal-attachment", "signal-avatar", "signal-group-avatar", "telegram-file")

    fun handles(reference: String?): Boolean = reference != null && reference.substringBefore(':') in schemes

    fun handles(uri: Uri): Boolean = uri.scheme in schemes
}

/** Loads `signal-…` references for Coil, from the core. */
class CoreMediaFetcher(private val reference: String, private val messenfeur: () -> Messenfeur?) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val core = messenfeur() ?: error("The local database is not open")
        val bytes = core.loadMediaBlocking(reference)
        return SourceFetchResult(
            source = ImageSource(Buffer().write(bytes), FileSystem.SYSTEM),
            mimeType = null,
            dataSource = CoilDataSource.NETWORK,
        )
    }

    class Factory(private val messenfeur: () -> Messenfeur?) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val text = data.toString()
            return if (CoreMedia.handles(text)) CoreMediaFetcher(text, messenfeur) else null
        }
    }
}

/**
 * A Media3 data source that plays `signal-…` references from memory and everything else with
 * the default sources (files, content URIs, HTTPS).
 */
@UnstableApi
class CoreMediaDataSource(private val messenfeur: () -> Messenfeur?, private val fallback: DataSource) : BaseDataSource(true) {
    private var bytes: ByteArray? = null
    private var position = 0
    private var remaining = 0
    private var uri: Uri? = null
    private var delegated = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        if (!CoreMedia.handles(dataSpec.uri)) {
            delegated = true
            return fallback.open(dataSpec)
        }
        transferInitializing(dataSpec)
        val core = messenfeur() ?: throw java.io.IOException("The local database is not open")
        val data = try {
            core.loadMediaBlocking(dataSpec.uri.toString())
        } catch (error: Exception) {
            throw java.io.IOException(error)
        }
        bytes = data
        position = dataSpec.position.toInt().coerceIn(0, data.size)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) data.size - position else min(dataSpec.length.toInt(), data.size - position)
        transferStarted(dataSpec)
        return remaining.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (delegated) return fallback.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0) return C.RESULT_END_OF_INPUT
        val data = bytes ?: return C.RESULT_END_OF_INPUT
        val count = min(length, remaining)
        System.arraycopy(data, position, buffer, offset, count)
        position += count
        remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (delegated) {
            delegated = false
            fallback.close()
            return
        }
        if (bytes != null) {
            bytes = null
            transferEnded()
        }
        uri = null
    }

    class Factory(private val context: Context, private val messenfeur: () -> Messenfeur?) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            CoreMediaDataSource(messenfeur, DefaultDataSource.Factory(context).createDataSource())
    }
}
