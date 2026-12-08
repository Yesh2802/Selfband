package com.noop.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.noop.BuildConfig
import com.noop.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Selfband self-updater.
 *
 * Every few hours (and on demand) it reads `latest.json` from the repo's `apk-builds` branch. When that
 * names a higher versionCode it downloads the APK, checks its SHA-256 against the manifest, and hands it
 * to Android's PackageInstaller. Android still decides whether a tap is needed: on Android 12+ an app
 * that installed itself may update silently; otherwise the user gets an "Update ready" notification.
 * Android also refuses any APK not signed with the installed app's key, so a wrong file cannot replace
 * Selfband. Nothing about the user or their data is sent: these are plain GETs of public files.
 */
object SelfUpdater {

    /** Public files on the repo's apk-builds branch (the repo must be public for this to work). */
    const val BASE_URL = "https://raw.githubusercontent.com/Yesh2802/Selfband/apk-builds/"
    const val API_MANIFEST_URL =
        "https://api.github.com/repos/Yesh2802/Selfband/contents/latest.json?ref=apk-builds"
    private const val MANIFEST = "latest.json"

    private const val PREFS = "selfband_update"
    private const val KEY_AUTO = "auto"
    private const val KEY_LAST_CHECK = "lastCheckMs"
    private const val KEY_LAST_RESULT = "lastResult"

    const val CHANNEL_ID = "selfband_updates"
    private const val NOTIFY_ID = 7301
    private const val WORK = "selfband.selfUpdate"
    const val INTERVAL_HOURS = 6L

    /** What the latest.json on the server says. */
    data class Manifest(
        val versionCode: Int,
        val versionName: String,
        val apk: String,
        val sha256: String,
        val notes: String,
    )

    /** The updater's state, for the App updates screen. */
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val versionName: String) : State
        data class Downloading(val versionName: String) : State
        data class Installing(val versionName: String) : State
        /** Downloaded and handed to Android, which wants a tap. [confirm] opens Android's install prompt;
         *  it is started from the App updates screen, because Android blocks it from the background. */
        data class WaitingForYou(val versionName: String, val confirm: Intent? = null) : State
        /** Downloaded, but Android has not yet allowed Selfband to install apps. */
        data class NeedsPermission(val versionName: String) : State
        data class Failed(val reason: Reason) : State
    }

    enum class Reason { OFFLINE_OR_PRIVATE, BAD_MANIFEST, DOWNLOAD, CHECKSUM, INSTALL }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()

    // MARK: pure helpers (unit-tested in SelfUpdaterTest)

    /** Parse latest.json, or null when any required field is missing or malformed. */
    fun parseManifest(json: String): Manifest? = runCatching {
        val o = JSONObject(json)
        val m = Manifest(
            versionCode = o.getInt("versionCode"),
            versionName = o.getString("versionName"),
            apk = o.getString("apk"),
            sha256 = o.getString("sha256").lowercase(),
            notes = o.optString("notes", ""),
        )
        // The APK must be a plain file name on the branch: no paths, no other hosts.
        val nameOk = m.apk.matches(Regex("[A-Za-z0-9._-]+\\.apk"))
        val hashOk = m.sha256.matches(Regex("[0-9a-f]{64}"))
        if (m.versionCode > 0 && nameOk && hashOk) m else null
    }.getOrNull()

    /** True when the server's build is newer than the one running. */
    fun isNewer(m: Manifest, installedVersionCode: Int): Boolean = m.versionCode > installedVersionCode

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // MARK: preferences

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun autoUpdate(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO, true)

    fun setAutoUpdate(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO, on).apply()
        if (on) ensureScheduled(ctx) else WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork(WORK)
    }

    fun lastCheckMs(ctx: Context): Long? = prefs(ctx).getLong(KEY_LAST_CHECK, 0L).takeIf { it > 0 }

    fun lastResult(ctx: Context): String? = prefs(ctx).getString(KEY_LAST_RESULT, null)

    private fun record(ctx: Context, result: String) {
        prefs(ctx).edit()
            .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            .putString(KEY_LAST_RESULT, result)
            .apply()
    }

    // MARK: schedule

    /** KEEP, like the app's other periodic workers, so opening the app does not restart the period. */
    fun ensureScheduled(ctx: Context) {
        if (!autoUpdate(ctx)) return
        val request = PeriodicWorkRequestBuilder<SelfUpdateWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
            // Waits for a connection and for the phone's battery not to be low, so update checks never
            // run when the battery is already struggling.
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        runCatching {
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }

    // MARK: check, download, install

    /**
     * Check the server and, when a newer build exists, download, verify and start installing it.
     * Safe to call from the screen and the worker at once: the second caller waits for the first.
     */
    suspend fun checkAndInstall(ctx: Context) = lock.withLock {
        val app = ctx.applicationContext
        _state.value = State.Checking
        val manifest = withContext(Dispatchers.IO) { fetchManifest() }
        if (manifest == null) {
            _state.value = State.Failed(Reason.OFFLINE_OR_PRIVATE)
            record(app, "failed:offline")
            return@withLock
        }
        if (!isNewer(manifest, BuildConfig.VERSION_CODE)) {
            _state.value = State.UpToDate(BuildConfig.VERSION_NAME)
            record(app, "uptodate:${BuildConfig.VERSION_NAME}")
            return@withLock
        }
        _state.value = State.Downloading(manifest.versionName)
        val apk = withContext(Dispatchers.IO) { download(app, manifest) }
        if (apk == null) {
            _state.value = State.Failed(Reason.DOWNLOAD)
            record(app, "failed:download")
            return@withLock
        }
        if (withContext(Dispatchers.IO) { sha256Hex(apk) } != manifest.sha256) {
            apk.delete()
            _state.value = State.Failed(Reason.CHECKSUM)
            record(app, "failed:checksum")
            return@withLock
        }
        if (!canInstall(app)) {
            _state.value = State.NeedsPermission(manifest.versionName)
            record(app, "permission:${manifest.versionName}")
            return@withLock
        }
        _state.value = State.Installing(manifest.versionName)
        record(app, "installing:${manifest.versionName}")
        val started = withContext(Dispatchers.IO) { runCatching { install(app, apk, manifest) }.isSuccess }
        if (!started) {
            _state.value = State.Failed(Reason.INSTALL)
            record(app, "failed:install")
        }
    }

    /** Whether Android lets Selfband install apps ("Install unknown apps" for Selfband). */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    /**
     * The manifest, read first from GitHub's API (which reflects a publish within about a minute) and,
     * if that fails or is rate-limited, from the raw file (whose download cache can lag up to 5 minutes).
     */
    private fun fetchManifest(): Manifest? =
        fetchManifestFrom(API_MANIFEST_URL, mapOf("Accept" to "application/vnd.github.raw"))
            ?: fetchManifestFrom(BASE_URL + MANIFEST, emptyMap())

    private fun fetchManifestFrom(url: String, headers: Map<String, String>): Manifest? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            parseManifest(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun download(ctx: Context, m: Manifest): File? = runCatching {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, m.apk)
        // A retry (after allowing installs, or a second tap) reuses the verified download.
        if (out.exists() && runCatching { sha256Hex(out) }.getOrNull() == m.sha256) return@runCatching out
        dir.listFiles()?.forEach { it.delete() }
        val conn = (URL(BASE_URL + m.apk).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        out
    }.getOrNull()

    private fun install(ctx: Context, apk: File, m: Manifest) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callback = Intent(ctx, UpdateInstallReceiver::class.java)
                .putExtra(UpdateInstallReceiver.EXTRA_VERSION, m.versionName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(ctx, sessionId, callback, flags)
            session.commit(pending.intentSender)
        }
    }

    internal fun onInstallResult(ctx: Context, status: Int, versionName: String, confirm: Intent?) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                _state.value = State.WaitingForYou(versionName, confirm?.let { Intent(it) })
                record(ctx, "waiting:$versionName")
                if (confirm != null) {
                    notifyReady(ctx, versionName, Intent(confirm))
                    // With Selfband on screen (a "Check now" tap) Android lets the prompt open at once;
                    // in the background this is refused and the notification above is the way in.
                    runCatching { ctx.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> record(ctx, "installed:$versionName")
            else -> {
                _state.value = State.Failed(Reason.INSTALL)
                record(ctx, "failed:install")
            }
        }
    }

    // MARK: notifications

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                ctx.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    private fun notifyReady(ctx: Context, versionName: String, confirm: Intent) {
        ensureChannel(ctx)
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(
            ctx, NOTIFY_ID, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(ctx, ctx.getString(R.string.update_ready_title, versionName), ctx.getString(R.string.update_ready_body), tap)
    }

    /** Shown once after an update lands, from [UpdatedReceiver]. */
    internal fun notifyUpdated(ctx: Context) {
        ensureChannel(ctx)
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            PendingIntent.getActivity(ctx, NOTIFY_ID + 1, it, PendingIntent.FLAG_IMMUTABLE)
        }
        post(
            ctx,
            ctx.getString(R.string.update_done_title, BuildConfig.VERSION_NAME),
            ctx.getString(R.string.update_done_body),
            open,
        )
    }

    private fun post(ctx: Context, title: String, body: String, tap: PendingIntent?) {
        val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_heart)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .apply { if (tap != null) setContentIntent(tap) }
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTIFY_ID, n) }
    }
}

/** The periodic background check. */
class SelfUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (SelfUpdater.autoUpdate(applicationContext)) {
            runCatching { SelfUpdater.checkAndInstall(applicationContext) }
        }
        // A failed check is simply retried at the next period.
        return Result.success()
    }
}

/** PackageInstaller reports the outcome of a commit here. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val version = intent.getStringExtra(EXTRA_VERSION) ?: ""
        @Suppress("DEPRECATION")
        val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        SelfUpdater.onInstallResult(context, status, version, confirm)
    }

    companion object {
        const val EXTRA_VERSION = "selfband.update.version"
    }
}

/** Runs in the NEW version right after an update replaces the app. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        SelfUpdater.notifyUpdated(context)
        SelfUpdater.ensureScheduled(context)
    }
}
