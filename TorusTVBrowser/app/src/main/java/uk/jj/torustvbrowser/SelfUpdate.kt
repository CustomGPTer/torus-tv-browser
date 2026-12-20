// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.annotation.SuppressLint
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
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64

/**
 * Torus TV Browser updates itself, so nobody has to carry an APK to the TV again.
 *
 * 1. Reads the signed torusapps.com catalogue (Ed25519, the same key as the Torus Apps app).
 * 2. Downloads the new APK from torusapps.com only.
 * 3. Checks the size and SHA-256 against the catalogue, then that the file really is this browser,
 *    newer, and signed with the same key as the copy on the TV.
 * 4. Hands it to Android's installer. Android 12 and later can update with no button press while the
 *    browser isn't open; older TVs show their usual "Update this app?" box.
 * Nothing about the TV or what you browse is sent; the catalogue is the same file for everyone.
 */
internal object TorusCatalogue {
    const val SLUG = "torus-tv-browser"
    private const val CATALOGUE = "${HOME_SITE}catalogue.json"
    private const val KEY = "w0UBOBm/Y9AEHf0UmYVuuedWubQzc2T6RRHzhpZuSYM="

    /** This app's entry in the signed catalogue: the newest version and exactly which file it is. */
    data class Entry(val version: String, val code: Long, val url: String, val size: Long, val sha256: String, val signer: String)

    /** True when [body] carries a valid catalogue seal. */
    fun sealed(body: ByteArray, sigText: String): Boolean = runCatching {
        Ed25519Verify.verify(Base64.getDecoder().decode(KEY), body, Base64.getMimeDecoder().decode(sigText.trim()))
    }.getOrDefault(false)

    /** Reads and checks the signed catalogue; null if it can't be read or the seal is wrong. */
    fun latest(): Entry? = runCatching {
        val body = get(CATALOGUE)
        if (!sealed(body, String(get("$CATALOGUE.sig"), Charsets.US_ASCII))) return@runCatching null
        val apps = org.json.JSONObject(String(body, Charsets.UTF_8)).getJSONArray("apps")
        val a = (0 until apps.length()).map { apps.getJSONObject(it) }.firstOrNull { it.optString("id") == SLUG } ?: return@runCatching null
        val f = a.getJSONArray("files").getJSONObject(0)
        val url = f.getString("url")
        require(url.startsWith(HOME_SITE))   // only ever download from torusapps.com
        Entry(a.getString("version"), a.optLong("version_code"), url, f.getLong("size"),
            f.getString("sha256").lowercase(), a.optString("signer_sha256").lowercase())
    }.getOrNull()

    /** Downloads [url] into [to], reporting progress from 0 to 1. */
    fun download(url: String, to: File, progress: (Float) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        try {
            check(c.responseCode == 200)
            val total = c.contentLengthLong.coerceAtLeast(1)
            var done = 0L; var last = 0L
            c.inputStream.use { inp -> to.outputStream().use { out ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (done - last > 64 * 1024) { last = done; progress((done.toFloat() / total).coerceAtMost(1f)) }
                }
            } }
            progress(1f)
        } finally { c.disconnect() }
    }

    private fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.useCaches = false
        try {
            check(c.responseCode == 200)
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    /** True when version name [a] is newer than [b] (1.0.10 is newer than 1.0.9). */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }
}

internal object SelfUpdate {
    enum class Phase { IDLE, CHECKING, UP_TO_DATE, DOWNLOADING, READY, INSTALLING, FAILED }
    data class State(val phase: Phase = Phase.IDLE, val version: String? = null, val progress: Float = 0f, val message: String? = null)

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    @Volatile var state = State()
        private set
    @Volatile private var entry: TorusCatalogue.Entry? = null
    @Volatile private var file: File? = null
    /** Called on the main thread whenever [state] changes. */
    var listener: (() -> Unit)? = null

    private fun set(s: State) { state = s; main.post { listener?.invoke() } }
    private fun dir(ctx: Context) = File(ctx.cacheDir, "update").apply { mkdirs() }

    /** The newer version waiting to be installed, if the last check found one. */
    fun waiting(): String? = entry?.version

    /** Android lets the browser install only after you allow it once ("Install unknown apps"). */
    fun allowed(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    /** Screens where that permission may be switched on, best first (TVs differ). */
    fun permissionIntents(ctx: Context): List<Intent> = listOf(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    /** Checks the catalogue (call off the main thread). With [fetch], also downloads and checks the new version. */
    fun check(ctx: Context, fetch: Boolean): TorusCatalogue.Entry? = synchronized(lock) {
        val app = ctx.applicationContext
        clearOld(app)
        val busy = state.phase == Phase.INSTALLING
        if (!busy && state.phase != Phase.READY) set(State(Phase.CHECKING, state.version))
        val e = TorusCatalogue.latest()
        BrowserStore(app).lastUpdateCheck = System.currentTimeMillis()
        if (e == null) {
            if (!busy && state.phase == Phase.CHECKING) set(State(Phase.FAILED, entry?.version, message = "Couldn't reach torusapps.com. Try again later."))
            return entry
        }
        if (!isNewer(e)) { entry = null; set(State(Phase.UP_TO_DATE, e.version)); return null }
        entry = e
        if (state.phase == Phase.READY && state.version == e.version && file?.exists() == true) return e
        if (busy) return e
        if (!fetch) { set(State(Phase.IDLE, e.version)); return e }
        fetchNow(app, e)
        e
    }

    private fun isNewer(e: TorusCatalogue.Entry): Boolean =
        if (e.code > 0) e.code > BuildConfig.VERSION_CODE else TorusCatalogue.newer(e.version, BuildConfig.VERSION_NAME)

    private fun fetchNow(ctx: Context, e: TorusCatalogue.Entry) {
        val f = File(dir(ctx), "TorusTVBrowser-${e.version}.apk")
        if (f.exists() && verify(ctx, f, e) == null) { file = f; set(State(Phase.READY, e.version, 1f)); return }
        val tmp = File(dir(ctx), "download.tmp")
        set(State(Phase.DOWNLOADING, e.version, 0f))
        val ok = runCatching { TorusCatalogue.download(e.url, tmp) { p -> set(State(Phase.DOWNLOADING, e.version, p)) } }.isSuccess
        if (!ok) { tmp.delete(); set(State(Phase.FAILED, e.version, message = "The download stopped. Check the TV's internet and try again.")); return }
        val bad = verify(ctx, tmp, e)
        if (bad != null) { tmp.delete(); set(State(Phase.FAILED, e.version, message = bad)); return }
        f.delete(); tmp.renameTo(f); file = f
        set(State(Phase.READY, e.version, 1f))
    }

    /** Downloads the waiting version (call off the main thread). */
    fun fetch(ctx: Context) = synchronized(lock) {
        val e = entry ?: return@synchronized
        if (state.phase == Phase.READY && file?.exists() == true) return@synchronized
        fetchNow(ctx.applicationContext, e)
    }

    /** Null when the file is exactly the version the signed catalogue describes; otherwise why not. */
    fun verify(ctx: Context, f: File, e: TorusCatalogue.Entry): String? {
        if (f.length() != e.size || sha256(f) != e.sha256) return "The download didn't match the signed list on torusapps.com, so it was thrown away."
        val info = ctx.packageManager.getPackageArchiveInfo(f.path, 0) ?: return "The download isn't a working app file."
        if (info.packageName != ctx.packageName) return "The download isn't Torus TV Browser."
        if (info.longVersionCode <= BuildConfig.VERSION_CODE) return "The download isn't newer than this version."
        val mine = mySigners(ctx)
        val theirs = ApkSigner.signers(f)
        if (mine.isEmpty() || theirs.isEmpty() || theirs != mine) return "The download isn't signed with Torus TV Browser's key, so it was thrown away."
        if (e.signer.isNotBlank() && e.signer !in mine) return "The signed list names a different key, so nothing was installed."
        return null
    }

    @SuppressLint("PackageManagerGetSignatures")
    fun mySigners(ctx: Context): Set<String> = runCatching {
        val i = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!
        val sigs = if (i.hasMultipleSigners()) i.apkContentsSigners else i.signingCertificateHistory.takeLast(1).toTypedArray()
        sigs.map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }.getOrDefault(emptySet())

    /** Starts the install. [quiet] is for background updates: never show anything, give up if Android wants a press. */
    fun install(ctx: Context, quiet: Boolean): Boolean {
        val app = ctx.applicationContext
        val f = file; val e = entry
        if (f == null || e == null || !f.exists() || !allowed(app)) return false
        if (verify(app, f, e) != null) { f.delete(); file = null; set(State(Phase.FAILED, e.version, message = "The saved download changed, so it was thrown away. Try again.")); return false }
        val pi = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(f.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        return runCatching {
            val id = pi.createSession(params)
            try {
                pi.openSession(id).use { s ->
                    s.openWrite("base.apk", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out, 128 * 1024) }; s.fsync(out) }
                    val i = Intent(app, UpdateReceiver::class.java).setPackage(app.packageName)
                        .putExtra(EXTRA_QUIET, quiet).putExtra(EXTRA_VERSION, e.version)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    set(State(Phase.INSTALLING, e.version, 1f))
                    BrowserStore(app).updatedFrom = BuildConfig.VERSION_NAME
                    s.commit(PendingIntent.getBroadcast(app, id, i, flags).intentSender)
                }
            } catch (x: Exception) { runCatching { pi.abandonSession(id) }; throw x }
            true
        }.getOrElse { set(State(Phase.FAILED, e.version, message = "Android couldn't start the update. Try again.")); false }
    }

    fun done(ctx: Context, status: Int, quiet: Boolean, version: String?, confirm: Intent?, message: String?, session: Int) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val act = MainActivity.current
                if (!quiet && confirm != null && act != null && MainActivity.visible) {
                    if (runCatching { act.startActivity(confirm) }.isFailure) set(State(Phase.READY, version, 1f))
                } else {
                    // In the background Android wants a press: keep it ready for the next time the browser is opened.
                    runCatching { ctx.packageManager.packageInstaller.abandonSession(session) }
                    BrowserStore(ctx).updatedFrom = null
                    set(State(Phase.READY, version, 1f))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> set(State(Phase.UP_TO_DATE, version))
            PackageInstaller.STATUS_FAILURE_ABORTED -> { BrowserStore(ctx).updatedFrom = null; set(State(Phase.READY, version, 1f)) }
            else -> {
                BrowserStore(ctx).updatedFrom = null
                set(State(Phase.FAILED, version, message = when (status) {
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough space on the TV. Free some space, then try again."
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "The TV blocked the update. Check that Torus TV Browser is allowed to install apps."
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> "A different copy of Torus TV Browser is on the TV, so it can't be updated in place."
                    else -> "The TV couldn't install the update." + (if (!message.isNullOrBlank()) " It said: ${message.trim().take(120)}" else "")
                }))
            }
        }
    }

    /** The version this copy was updated from, once, so the browser can say "Updated to …". */
    fun justUpdatedFrom(ctx: Context): String? {
        val store = BrowserStore(ctx)
        val from = store.updatedFrom ?: return null
        store.updatedFrom = null
        return from.takeIf { it != BuildConfig.VERSION_NAME }
    }

    private fun clearOld(ctx: Context) {
        dir(ctx).listFiles()?.forEach { f ->
            val v = f.name.removePrefix("TorusTVBrowser-").removeSuffix(".apk")
            if (f.name.endsWith(".tmp") && state.phase != Phase.DOWNLOADING) f.delete()
            else if (f.name.startsWith("TorusTVBrowser-") && !TorusCatalogue.newer(v, BuildConfig.VERSION_NAME)) f.delete()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(128 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return hex(md.digest())
    }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    const val EXTRA_QUIET = "quiet"
    const val EXTRA_VERSION = "version"
}

/** Hears back from Android's installer. */
internal class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        @Suppress("DEPRECATION")
        val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
        SelfUpdate.done(ctx, status, intent.getBooleanExtra(SelfUpdate.EXTRA_QUIET, false), intent.getStringExtra(SelfUpdate.EXTRA_VERSION),
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1))
    }
}

/**
 * Twice a day, with internet: checks the signed catalogue and, with automatic updates on, downloads a new
 * version and (Android 12 and later) installs it while the browser isn't open. If Android wants a press,
 * the update waits for the next time the browser is opened.
 */
internal class UpdateJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val auto = BrowserStore(applicationContext).autoUpdate
        if (!auto) return false   // switched off: the browser makes no update checks of its own
        worker = Thread {
            val e = runCatching { SelfUpdate.check(applicationContext, fetch = true) }.getOrNull()
            if (e != null && SelfUpdate.state.phase == SelfUpdate.Phase.READY && !MainActivity.visible &&
                Build.VERSION.SDK_INT >= 31 && SelfUpdate.allowed(applicationContext)) {
                SelfUpdate.install(applicationContext, quiet = true)
            }
            jobFinished(params, e != null && SelfUpdate.state.phase == SelfUpdate.Phase.FAILED)
        }.apply { name = "torus-update"; start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val ID = 7001

        /** Keeps the twice-daily check booked; it carries on after the TV restarts. */
        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(ID) != null) return
            runCatching {
                js.schedule(JobInfo.Builder(ID, ComponentName(ctx, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresStorageNotLow(true)
                    .setPeriodic(12 * 60 * 60 * 1000L, 2 * 60 * 60 * 1000L)
                    .setPersisted(true)
                    .build())
            }
        }
    }
}
