package com.dynamicisland

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.startSafely
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates from the GitHub releases of this repository. The only network traffic the app makes:
 * one request for the latest release (by hand, or once a day if allowed) and the APK download
 * when the user taps it. Android installs the APK only if it is signed with the same key.
 */
object Updater {
    private const val TAG = "Updater"
    private const val API = "https://api.github.com/repos/Sooeeren/dynamic-island/releases/latest"
    const val RELEASES = "https://github.com/Sooeeren/dynamic-island/releases"
    private const val JOB_ID = 4201
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val ACTION_INSTALLED = "com.dynamicisland.UPDATE_INSTALLED"

    data class Release(val version: String, val apkUrl: String, val size: Long, val notes: String)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val r: Release) : State
        data class Downloading(val r: Release, val percent: Int) : State
        data class Installing(val r: Release) : State
        data class Failed(val message: String, val r: Release? = null) : State
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()

    @Volatile var state: State = State.Idle
        private set

    // Own file: the island reacts to every change in its settings file.
    private fun sp(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun autoCheck(ctx: Context) = sp(ctx).getBoolean("auto", true)
    fun setAutoCheck(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean("auto", on).apply()
        schedule(ctx)
    }

    fun lastCheck(ctx: Context) = sp(ctx).getLong("last_check", 0L)

    fun current(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    /** The newest release seen by any check, kept so the home screen can show it without asking again. */
    fun known(ctx: Context): Release? {
        val p = sp(ctx)
        val v = p.getString("latest", null) ?: return null
        if (!isNewer(v, current(ctx))) return null
        return Release(v, p.getString("latest_url", null) ?: return null, p.getLong("latest_size", -1), p.getString("latest_notes", "") ?: "")
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private fun set(s: State) = main.post { state = s; listeners.toList().forEach { it() } }

    /** "0.10.1" > "0.9"; anything that isn't a number counts as 0. */
    fun isNewer(a: String, b: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    // ---- checking ---------------------------------------------------------------------------

    /** Asks GitHub in the background; [quiet] (the daily job) doesn't show "Checking…" or errors. */
    fun check(ctx: Context, quiet: Boolean = false, done: ((Release?) -> Unit)? = null) {
        val app = ctx.applicationContext
        if (state is State.Checking || state is State.Downloading || state is State.Installing) { done?.invoke(null); return }
        if (!quiet) set(State.Checking)
        Thread {
            val r = runCatching { fetchLatest(app) }
            r.exceptionOrNull()?.let { Log.w(TAG, "Check failed", it) }
            if (r.isSuccess) sp(app).edit().putLong("last_check", System.currentTimeMillis()).apply()
            val newer = r.getOrNull()?.takeIf { isNewer(it.version, current(app)) }
            when {
                r.isFailure && !quiet -> set(State.Failed(
                    if (r.exceptionOrNull()?.message == "HTTP 404") "GitHub has no public release to check. The repository may be private."
                    else "Couldn't reach GitHub. Check your connection and try again."))
                newer != null -> set(State.Available(newer))
                r.isSuccess && !quiet -> set(State.UpToDate)
            }
            main.post { done?.invoke(newer) }
        }.start()
    }

    private fun fetchLatest(ctx: Context): Release? {
        val c = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "DynamicIsland-Updater")
        }
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val version = json.getString("tag_name").removePrefix("v")
            val assets = json.optJSONArray("assets")
            var apk: JSONObject? = null
            for (i in 0 until (assets?.length() ?: 0)) {
                val a = assets!!.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) { apk = a; break }
            }
            apk ?: return null
            val rel = Release(version, apk.getString("browser_download_url"), apk.optLong("size", -1), plain(json.optString("body")))
            sp(ctx).edit().putString("latest", rel.version).putString("latest_url", rel.apkUrl)
                .putLong("latest_size", rel.size).putString("latest_notes", rel.notes).apply()
            return rel
        } finally {
            c.disconnect()
        }
    }

    /** Release notes are Markdown; the settings page shows plain text. */
    private fun plain(md: String) = md.replace("\r", "").lines()
        .map { it.replace(Regex("^#+\\s*"), "").replace("**", "").replace("`", "").replace(Regex("^\\s*- "), "• ") }
        .joinToString("\n").trim()

    // ---- installing -------------------------------------------------------------------------

    /** Downloads the APK and hands it to Android's installer, which asks the user to confirm. */
    fun install(ctx: Context, r: Release) {
        val app = ctx.applicationContext
        if (state is State.Downloading || state is State.Installing) return
        set(State.Downloading(r, 0))
        Thread {
            try {
                val file = download(app, r)
                set(State.Installing(r))
                commit(app, file)
            } catch (e: Exception) {
                Log.w(TAG, "Update failed", e)
                set(State.Failed("The download didn't finish. Try again.", r))
            }
        }.start()
    }

    private fun download(ctx: Context, r: Release): File {
        val file = File(ctx.cacheDir, "update.apk")
        val c = (URL(r.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "DynamicIsland-Updater")
        }
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            val total = if (r.size > 0) r.size else c.contentLengthLong
            var read = 0L
            var shown = -1
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        val pct = if (total > 0) (read * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (pct != shown) { shown = pct; set(State.Downloading(r, pct)) }
                    }
                }
            }
            if (r.size > 0 && read != r.size) error("Size mismatch: $read of ${r.size}")
            return file
        } finally {
            c.disconnect()
        }
    }

    private fun commit(ctx: Context, file: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(ctx.packageName) }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            file.inputStream().use { input ->
                s.openWrite("app.apk", 0, file.length()).use { out -> input.copyTo(out); s.fsync(out) }
            }
            val intent = Intent(ctx, UpdateReceiver::class.java).setAction(ACTION_INSTALLED)
            // Mutable: the installer adds the status and the confirmation intent.
            val sender = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(sender.intentSender)
        }
    }

    internal fun onInstallStatus(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val r = (state as? State.Installing)?.r
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) ctx.startSafely(confirm)
            }
            // On success Android restarts the app, so this is rarely seen.
            PackageInstaller.STATUS_SUCCESS -> set(State.Idle)
            PackageInstaller.STATUS_FAILURE_ABORTED -> set(if (r != null) State.Available(r) else State.Idle)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                set(State.Failed("Android refused the update because it's signed with a different key. Install it from GitHub by hand.", r))
            else -> set(State.Failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android couldn't install the update.", r))
        }
    }

    // ---- daily check ------------------------------------------------------------------------

    /** Keeps the daily job in line with the setting. Called when the island or the settings app starts. */
    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (!autoCheck(ctx)) { js.cancel(JOB_ID); return }
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(JobInfo.Builder(JOB_ID, ComponentName(ctx, UpdateJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(DAY_MS)
            .build())
    }

    /** Daily job: tells the user once per version, in the island itself. */
    internal fun runDaily(ctx: Context, done: () -> Unit) {
        if (!autoCheck(ctx) || System.currentTimeMillis() - lastCheck(ctx) < DAY_MS / 2) { done(); return }
        check(ctx, quiet = true) { r ->
            if (r != null && sp(ctx).getString("told", null) != r.version) announce(ctx, r)
            done()
        }
    }

    private fun announce(ctx: Context, r: Release) {
        val c = IslandBus.controller ?: return // the home screen shows it next time
        sp(ctx).edit().putString("told", r.version).apply()
        c.alert(AlertData(ctx.icon(R.drawable.ic_download), Palette.BLUE, "Update available", "Dynamic Island ${r.version}",
            durationMs = 6000, group = "update", onClick = { c.openSettings(MainActivity.PAGE_UPDATES) }))
    }
}

class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Updater.runDaily(this) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) = Updater.onInstallStatus(ctx, intent)
}
