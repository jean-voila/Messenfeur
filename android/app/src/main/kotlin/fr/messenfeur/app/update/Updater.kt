package fr.messenfeur.app.update

import android.Manifest
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import fr.messenfeur.app.BuildConfig
import fr.messenfeur.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Messenfeur's own updates, for the APK published on GitHub: once a day, when the app opens, it
 * looks for a newer release and asks in a dialog. The APK then downloads in the background with
 * the system's download notification, its SHA-256 is checked against the one published with it,
 * and Android's installer starts as soon as it is there. Builds made for a store
 * ([BuildConfig.SELF_UPDATE] false), debug and demo builds never look.
 */
object Updater {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: UpdateCheck.Release) : State
        /** [progress] from 0 to 1, or null while the size is not known yet. */
        data class Downloading(val release: UpdateCheck.Release, val progress: Float?) : State
        data class Installing(val release: UpdateCheck.Release) : State
        /** Android's installer waits for the person to confirm. */
        data class Confirm(val release: UpdateCheck.Release) : State
        data class Failed(val release: UpdateCheck.Release?) : State
    }

    val enabled: Boolean get() = BuildConfig.SELF_UPDATE && !BuildConfig.DEBUG && !BuildConfig.DEMO

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutableState.asStateFlow()

    /** The release the dialog offers, until the person answers. */
    private val mutablePrompt = MutableStateFlow<UpdateCheck.Release?>(null)
    val prompt: StateFlow<UpdateCheck.Release?> = mutablePrompt.asStateFlow()

    private var progressJob: Job? = null
    private var pendingConfirmation: Intent? = null

    private fun store(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** When the app opens: a check once a day, and the state of a download already started. */
    fun onAppOpened(context: Context) {
        if (!enabled) return
        val app = context.applicationContext
        cleanInstalled(app)
        resumeDownload(app)
        val now = System.currentTimeMillis()
        if (now - store(app).getLong(KEY_LAST_CHECK, 0L) >= CHECK_INTERVAL_MS) {
            scope.launch { check(app, manual = false) }
        }
    }

    /** Looks now. A manual check offers the newest version even if the person said "Later". */
    suspend fun check(context: Context, manual: Boolean) {
        if (!enabled) return
        val current = mutableState.value
        if (current is State.Downloading || current is State.Installing || current is State.Checking) return
        mutableState.value = State.Checking
        val releases = withContext(Dispatchers.IO) { runCatching { UpdateCheck.fetchReleases() }.getOrNull() }
        if (releases == null) {
            mutableState.value = if (manual) State.Failed(null) else State.Idle
            return
        }
        store(context).edit { putLong(KEY_LAST_CHECK, System.currentTimeMillis()) }
        val newest = UpdateCheck.newestUpdate(BuildConfig.VERSION_NAME, releases)?.takeIf { it.apkUrl != null }
        if (newest == null) {
            mutableState.value = State.UpToDate
            return
        }
        mutableState.value = State.Available(newest)
        if (manual || store(context).getString(KEY_DISMISSED, null) != newest.tag) mutablePrompt.value = newest
    }

    /** "Later": the dialog does not come back for this version; Settings still offers it. */
    fun dismiss(context: Context) {
        val release = mutablePrompt.value ?: return
        store(context).edit { putString(KEY_DISMISSED, release.tag) }
        mutablePrompt.value = null
    }

    /** Starts the download in the background. */
    fun download(context: Context, release: UpdateCheck.Release) {
        val app = context.applicationContext
        mutablePrompt.value = null
        val apkUrl = release.apkUrl ?: return
        // Android asks once to let Messenfeur install apps; the download goes on meanwhile.
        if (!app.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${app.packageName}".toUri())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        val folder = updatesFolder(app)
        folder.listFiles()?.forEach { it.delete() }
        val name = "Messenfeur-${release.version}.apk"
        val request = DownloadManager.Request(apkUrl.toUri())
            .setTitle(app.getString(R.string.update_version, release.version))
            .setDescription(app.getString(R.string.update_downloading))
            .setMimeType(APK_TYPE)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(app, UPDATES_FOLDER, name)
        val manager = app.getSystemService(DownloadManager::class.java)
        val id = manager.enqueue(request)
        store(app).edit {
            putLong(KEY_DOWNLOAD_ID, id)
            putString(KEY_DOWNLOAD_TAG, release.tag)
            putString(KEY_DOWNLOAD_URL, release.url)
            putString(KEY_DOWNLOAD_APK, apkUrl)
            putString(KEY_DOWNLOAD_CHECKSUM, release.checksumUrl)
        }
        mutableState.value = State.Downloading(release, null)
        followProgress(app, id, release)
    }

    /** Called by [UpdateDownloadReceiver] when the system's download ends. */
    internal fun onDownloadFinished(context: Context, id: Long) {
        val app = context.applicationContext
        val prefs = store(app)
        if (id < 0 || prefs.getLong(KEY_DOWNLOAD_ID, -1L) != id) return
        val release = storedRelease(app) ?: return
        progressJob?.cancel()
        val manager = app.getSystemService(DownloadManager::class.java)
        val file = manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val local = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
            if (status == DownloadManager.STATUS_SUCCESSFUL && local != null) local.toUri().path?.let(::File) else null
        }
        prefs.edit { remove(KEY_DOWNLOAD_ID) }
        if (file == null || !file.isFile) {
            fail(app, release)
            return
        }
        mutableState.value = State.Installing(release)
        scope.launch {
            val verified = withContext(Dispatchers.IO) { runCatching { verify(app, file, release) }.getOrDefault(false) }
            if (!verified) {
                file.delete()
                fail(app, release)
                return@launch
            }
            val started = withContext(Dispatchers.IO) { runCatching { install(app, file) }.isSuccess }
            if (!started) fail(app, release)
        }
    }

    /** Called by [UpdateInstallReceiver] with what Android's installer says. */
    internal fun onInstallStatus(context: Context, intent: Intent) {
        val app = context.applicationContext
        val release = storedRelease(app)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT))
                    ?: return fail(app, release)
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                release?.let { mutableState.value = State.Confirm(it) }
                if (inForeground()) {
                    runCatching { app.startActivity(confirm) }.onFailure { remindToConfirm(app, confirm, release) }
                } else {
                    // Android does not let an app in the background open the installer: it opens
                    // when Messenfeur comes back, or from the notification.
                    pendingConfirmation = confirm
                    remindToConfirm(app, confirm, release)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID)
                mutableState.value = State.UpToDate
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                // The person said no: the update stays on offer.
                mutableState.value = release?.let { State.Available(it) } ?: State.Idle
            }
            else -> fail(app, release)
        }
    }

    /** When an activity resumes: opens an installer confirmation that waited for the app. */
    fun onForeground(context: Context) {
        val confirm = pendingConfirmation ?: return
        pendingConfirmation = null
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        runCatching { context.startActivity(confirm) }
    }

    private fun inForeground() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun fail(context: Context, release: UpdateCheck.Release?) {
        progressJob?.cancel()
        mutableState.value = State.Failed(release)
        updatesFolder(context).listFiles()?.forEach { it.delete() }
    }

    /** The download's progress while it runs, read from the download manager. */
    private fun followProgress(context: Context, id: Long, release: UpdateCheck.Release) {
        progressJob?.cancel()
        progressJob = scope.launch {
            val manager = context.getSystemService(DownloadManager::class.java)
            while (isActive) {
                val row = withContext(Dispatchers.IO) {
                    manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use null
                        Triple(
                            cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                            cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                            cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                        )
                    }
                }
                when (row?.first) {
                    null, DownloadManager.STATUS_FAILED -> return@launch fail(context, release)
                    DownloadManager.STATUS_SUCCESSFUL -> return@launch onDownloadFinished(context, id)
                    else -> {
                        val (_, done, total) = row
                        if (mutableState.value is State.Downloading) {
                            mutableState.value = State.Downloading(release, if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null)
                        }
                    }
                }
                delay(500)
            }
        }
    }

    private fun resumeDownload(context: Context) {
        val id = store(context).getLong(KEY_DOWNLOAD_ID, -1L)
        if (id < 0 || mutableState.value is State.Downloading) return
        val release = storedRelease(context) ?: return
        mutableState.value = State.Downloading(release, null)
        followProgress(context, id, release)
    }

    private fun storedRelease(context: Context): UpdateCheck.Release? {
        val prefs = store(context)
        val tag = prefs.getString(KEY_DOWNLOAD_TAG, null) ?: return null
        return UpdateCheck.Release(
            tag = tag,
            url = prefs.getString(KEY_DOWNLOAD_URL, null).orEmpty(),
            draft = false,
            prerelease = false,
            apkUrl = prefs.getString(KEY_DOWNLOAD_APK, null),
            checksumUrl = prefs.getString(KEY_DOWNLOAD_CHECKSUM, null),
        )
    }

    /** Removes an APK the installed version already replaced. */
    private fun cleanInstalled(context: Context) {
        val tag = store(context).getString(KEY_DOWNLOAD_TAG, null) ?: return
        val downloaded = Version.parse(UpdateCheck.versionOf(tag)) ?: return
        val installed = Version.parse(BuildConfig.VERSION_NAME) ?: return
        if (installed >= downloaded && store(context).getLong(KEY_DOWNLOAD_ID, -1L) < 0) {
            updatesFolder(context).listFiles()?.forEach { it.delete() }
            store(context).edit { remove(KEY_DOWNLOAD_TAG) }
        }
    }

    /**
     * The APK is this app, newer, signed by the same key as the installed one, and has the
     * SHA-256 published with the release.
     */
    private fun verify(context: Context, file: File, release: UpdateCheck.Release): Boolean {
        val checksumUrl = release.checksumUrl ?: return false
        val expected = fetchText(checksumUrl)?.trim()?.substringBefore(' ')?.lowercase() ?: return false
        if (expected.length != 64 || sha256(file) != expected) return false
        val manager = context.packageManager
        val archive = manager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = manager.getPackageInfo(context.packageName, 0)
        if (archive.longVersionCode < installed.longVersionCode) return false
        val certificates = archive.signingInfo?.apkContentsSigners.orEmpty()
        if (certificates.isEmpty()) return false
        return certificates.all { manager.hasSigningCertificate(context.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }
    }

    /** Hands the APK to Android's installer; its answer comes to [UpdateInstallReceiver]. */
    private fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            // Once Messenfeur installed itself, Android lets it update without asking again.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                file.inputStream().use { input ->
                    session.openWrite("base.apk", 0, file.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val status = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, status, flags).intentSender)
            }
        } catch (error: Exception) {
            runCatching { installer.abandonSession(id) }
            throw error
        }
    }

    private fun remindToConfirm(context: Context, confirm: Intent, release: UpdateCheck.Release?) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, NOTIFICATION_ID, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_ready))
            .setContentText(release?.let { context.getString(R.string.update_version, it.version) })
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private fun updatesFolder(context: Context) = context.getExternalFilesDir(UPDATES_FOLDER) ?: File(context.filesDir, UPDATES_FOLDER)

    private fun fetchText(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "Messenfeur")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) null else connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 0x0FEED
    private const val APK_TYPE = "application/vnd.android.package-archive"
    private const val UPDATES_FOLDER = "updates"
    internal const val ACTION_INSTALL_STATUS = "fr.messenfeur.update.INSTALL_STATUS"
    private const val KEY_LAST_CHECK = "last_check"
    private const val KEY_DISMISSED = "dismissed_tag"
    private const val KEY_DOWNLOAD_ID = "download_id"
    private const val KEY_DOWNLOAD_TAG = "download_tag"
    private const val KEY_DOWNLOAD_URL = "download_url"
    private const val KEY_DOWNLOAD_APK = "download_apk"
    private const val KEY_DOWNLOAD_CHECKSUM = "download_checksum"
}

/** The system's download of an update ended. */
class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        Updater.onDownloadFinished(context, intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L))
    }
}

/** What Android's installer says about an update. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Updater.ACTION_INSTALL_STATUS) return
        Updater.onInstallStatus(context, intent)
    }
}
