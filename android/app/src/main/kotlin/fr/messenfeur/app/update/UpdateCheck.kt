package fr.messenfeur.app.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import fr.messenfeur.app.BuildConfig
import fr.messenfeur.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Once a day, when the app opens, asks GitHub for Messenfeur's releases and, when one is newer
 * than the installed version, posts a notification that opens its page. Nothing is downloaded or
 * installed: the person updates from the release page. Release builds only.
 */
class UpdateCheck(private val context: Context) {

    private val store = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    suspend fun runIfDue(now: Long = System.currentTimeMillis()) {
        if (BuildConfig.DEBUG || BuildConfig.DEMO) return
        if (now - store.getLong(KEY_LAST_CHECK, 0L) < INTERVAL_MS) return
        val releases = withContext(Dispatchers.IO) { runCatching { fetchReleases() }.getOrNull() } ?: return
        store.edit { putLong(KEY_LAST_CHECK, now) }
        val newest = newestUpdate(BuildConfig.VERSION_NAME, releases) ?: return
        if (store.getString(KEY_NOTIFIED, null) == newest.tag) return
        if (notify(newest)) store.edit { putString(KEY_NOTIFIED, newest.tag) }
    }

    private fun fetchReleases(): List<Release> {
        val connection = URL(RELEASES_URL).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Messenfeur")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return emptyList()
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val array = JSONArray(body)
            return (0 until array.length()).map { index ->
                val release = array.getJSONObject(index)
                Release(
                    tag = release.getString("tag_name"),
                    url = release.getString("html_url"),
                    draft = release.optBoolean("draft"),
                    prerelease = release.optBoolean("prerelease"),
                )
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun notify(release: Release): Boolean {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(Intent.ACTION_VIEW, Uri.parse(release.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_available))
            .setContentText(context.getString(R.string.update_version, versionOf(release.tag)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return true
    }

    data class Release(val tag: String, val url: String, val draft: Boolean, val prerelease: Boolean)

    companion object {
        private const val RELEASES_URL = "https://api.github.com/repos/jean-voila/Messenfeur/releases?per_page=20"
        private const val INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val TIMEOUT_MS = 15_000
        private const val CHANNEL = "updates"
        private const val NOTIFICATION_ID = 0x0FEED
        private const val KEY_LAST_CHECK = "last_check"
        private const val KEY_NOTIFIED = "notified_tag"

        /** The newest published release above [installed]; pre-releases count only while a pre-release is installed. */
        fun newestUpdate(installed: String, releases: List<Release>): Release? {
            val current = Version.parse(installed) ?: return null
            return releases
                .filter { !it.draft && (current.isPrerelease || !it.prerelease) }
                .mapNotNull { release -> Version.parse(versionOf(release.tag))?.let { release to it } }
                .filter { (_, version) -> version > current }
                .maxByOrNull { (_, version) -> version }
                ?.first
        }

        fun versionOf(tag: String): String = tag.removePrefix("v")
    }
}

/** A semantic version (major.minor.patch, with an optional dotted pre-release such as beta.2). */
data class Version(val numbers: List<Int>, val prerelease: List<String>) : Comparable<Version> {

    val isPrerelease get() = prerelease.isNotEmpty()

    override fun compareTo(other: Version): Int {
        for (index in 0 until maxOf(numbers.size, other.numbers.size)) {
            val difference = numbers.getOrElse(index) { 0 } - other.numbers.getOrElse(index) { 0 }
            if (difference != 0) return difference
        }
        // A release sorts after its own pre-releases.
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) return other.prerelease.size.coerceAtMost(1) - prerelease.size.coerceAtMost(1)
        for (index in 0 until maxOf(prerelease.size, other.prerelease.size)) {
            val mine = prerelease.getOrNull(index) ?: return -1
            val theirs = other.prerelease.getOrNull(index) ?: return 1
            val difference = compareIdentifiers(mine, theirs)
            if (difference != 0) return difference
        }
        return 0
    }

    private fun compareIdentifiers(a: String, b: String): Int {
        val x = a.toIntOrNull()
        val y = b.toIntOrNull()
        return when {
            x != null && y != null -> x.compareTo(y)
            x != null -> -1
            y != null -> 1
            else -> a.compareTo(b)
        }
    }

    companion object {
        fun parse(text: String): Version? {
            val core = text.substringBefore('+')
            val numbers = core.substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
            val prerelease = if ('-' in core) core.substringAfter('-').split('.').filter(String::isNotEmpty) else emptyList()
            return Version(numbers, prerelease)
        }
    }
}
