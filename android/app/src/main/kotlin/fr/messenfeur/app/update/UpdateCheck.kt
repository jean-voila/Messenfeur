package fr.messenfeur.app.update

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads Messenfeur's releases on GitHub and finds the newest one above the installed version,
 * with its APK and checksum. [Updater] decides when to ask and installs it.
 */
object UpdateCheck {
    private const val RELEASES_URL = "https://api.github.com/repos/jean-voila/Messenfeur/releases?per_page=20"
    private const val TIMEOUT_MS = 15_000

    /** The releases, newest first as GitHub lists them; null when GitHub could not be reached. */
    fun fetchReleases(): List<Release>? {
        val connection = URL(RELEASES_URL).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Messenfeur")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return parseReleases(body)
        } finally {
            connection.disconnect()
        }
    }

    /** GitHub's release list, with the Android APK and its checksum among each release's files. */
    fun parseReleases(json: String): List<Release> {
        val array = JSONArray(json)
        return (0 until array.length()).map { index ->
            val release = array.getJSONObject(index)
            val assets = release.optJSONArray("assets")
            val files = (0 until (assets?.length() ?: 0)).associate { asset ->
                val item = assets!!.getJSONObject(asset)
                item.getString("name") to item.getString("browser_download_url")
            }
            val apk = files.keys.firstOrNull { it.startsWith("Messenfeur-") && it.endsWith(".apk") }
            Release(
                tag = release.getString("tag_name"),
                url = release.getString("html_url"),
                draft = release.optBoolean("draft"),
                prerelease = release.optBoolean("prerelease"),
                apkUrl = apk?.let(files::get),
                checksumUrl = apk?.let { files["$it.sha256"] },
            )
        }
    }

    data class Release(
        val tag: String,
        val url: String,
        val draft: Boolean,
        val prerelease: Boolean,
        val apkUrl: String? = null,
        val checksumUrl: String? = null,
    ) {
        val version: String get() = versionOf(tag)
    }

    /**
     * The newest published Android release above [installed] that has an APK; pre-releases
     * count only while a pre-release is installed. Tags of other apps (ios-v…) never match.
     */
    fun newestUpdate(installed: String, releases: List<Release>): Release? {
        val current = Version.parse(installed) ?: return null
        return releases
            .filter { !it.draft && it.tag.startsWith("v") && (current.isPrerelease || !it.prerelease) }
            .mapNotNull { release -> Version.parse(versionOf(release.tag))?.let { release to it } }
            .filter { (_, version) -> version > current }
            .maxByOrNull { (_, version) -> version }
            ?.first
    }

    fun versionOf(tag: String): String = tag.removePrefix("v")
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
