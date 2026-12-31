package com.homedeck.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import com.homedeck.HomeDeckApp
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.glucoseCalm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val RELEASES = "https://api.github.com/repos/0nyxdev/homedeck/releases"
/** The last version that didn't note which one it was, for a Show updated from it. */
private const val BEFORE_NOTES = "2026.12.76"
private const val CHECK_DAY_MS = 10 * 60_000L
/** In quiet hours. */
private const val CHECK_NIGHT_MS = 6 * 60 * 60_000L
/** An update restarts the clock, so by itself it waits until nobody has touched the screen for this long. */
private const val IDLE_MS = 10 * 60_000L
/** After a download that failed or was put off. */
private const val RETRY_MS = 60 * 60_000L
private const val RETRY_NOTES_MS = 10 * 60_000L
private const val MAX_APK_BYTES = 100_000_000L

@Serializable
internal data class ReleaseAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    /** "sha256:<hex>" */
    val digest: String? = null,
)

@Serializable
internal data class Release(
    @SerialName("tag_name") val tag: String = "",
    val body: String? = null,
    val assets: List<ReleaseAsset> = emptyList(),
) {
    val apk get() = assets.firstOrNull { it.name.startsWith("homedeck-") && it.name.endsWith(".apk") }

    /** The points under "What's new" in the release text; WHATSNEW.md is where they are written. */
    val notes get() = body.orEmpty().lines().map { it.trim() }
        .dropWhile { !it.equals("## What's new", ignoreCase = true) }.drop(1).takeWhile { !it.startsWith("#") }
        .filter { it.startsWith("- ") || it.startsWith("* ") }.map { it.drop(2).replace("**", "") }
}

/** What someone going from version [after] to [upTo] gets, over every release between, in the order of [releases]. */
internal fun whatsNew(releases: List<Release>, after: String, upTo: String): List<String> =
    releases.filter { r -> r.tag.removePrefix("v").let { newer(it, after) && !newer(it, upTo) } }.flatMap { it.notes }.distinct()

/** The APK's own version: a release that only changed the companion carries the previous APK. */
internal val ReleaseAsset.version get() = name.removePrefix("homedeck-").removeSuffix(".apk")

/** True when [candidate] is a later CalVer release than [current]; anything else is never newer. */
internal fun newer(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 && v.count { c -> c == '.' } == 2 }
    val (a, b) = (parts(candidate) ?: return false) to (parts(current) ?: return false)
    return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
}

/** Whether to restart for code compiled at [compiled], in a process begun at [started] (both wall time). Once per [compiled], so a clock that jumped can't cause restart after restart. */
internal fun restartFor(compiled: Long, started: Long, restartedFor: Long): Boolean = compiled > started && compiled != restartedFor

/** What the clock and Settings show. [version] is the update waiting, if any, and [notes] what is new in it. */
internal data class UpdateState(val version: String? = null, val busy: Boolean = false, val message: String? = null, val notes: List<String> = emptyList())

/** What this version brought since [from], until someone has read it. */
internal data class Installed(val from: String, val notes: List<String>)

/** Finds HomeDeck releases on GitHub and installs them over this copy: silently as device owner, otherwise after Android's own prompt. */
internal class Updater(private val app: HomeDeckApp) {
    val state = MutableStateFlow(UpdateState())
    val current: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()

    val installed = MutableStateFlow<Installed?>(null)
    /** The update that is waiting has been asked about. */
    val prompt = MutableStateFlow(false)

    /** When the screen was last touched, in elapsed time. */
    @Volatile var lastTouch = SystemClock.elapsedRealtime()

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.MINUTES).build()
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val working = Mutex()
    private var asset: ReleaseAsset? = null

    fun start(scope: CoroutineScope) {
        // A development build would replace itself with the release.
        if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return
        scope.launch { findWhatsNew() }
        scope.launch {
            var lastCheck: Long? = null
            var retryAt = 0L
            while (true) {
                delay(60_000L)
                if (!app.settingsRepo.settings.first().autoUpdate) continue
                val now = SystemClock.elapsedRealtime()
                if (lastCheck == null || now - lastCheck >= (if (app.inQuietHours()) CHECK_NIGHT_MS else CHECK_DAY_MS)) {
                    lastCheck = now
                    check(quietly = true)
                }
                val version = state.value.version ?: continue
                // Once per version, so one that won't install can't restart the clock over and over.
                if (prefs.getString("tried", null) != version && now >= retryAt && quiet()) {
                    retryAt = now + RETRY_MS
                    install(byItself = true)
                }
            }
        }
    }

    private suspend fun findWhatsNew() {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val from = prefs.getString("notesRead", null) ?: if (info.firstInstallTime == info.lastUpdateTime) current else BEFORE_NOTES
        if (!newer(current, from)) return notesRead()
        while (true) {
            try {
                val notes = whatsNew(json.decodeFromString(withContext(Dispatchers.IO) { get(RELEASES) }), from, current)
                if (notes.isEmpty()) notesRead() else installed.value = Installed(from, notes)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Updater", "What's new", e)
                delay(RETRY_NOTES_MS)
            }
        }
    }

    fun notesRead() {
        prefs.edit { putString("notesRead", current) }
        installed.value = null
    }

    private fun get(url: String): String =
        http.newCall(Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()).execute().use {
            if (!it.isSuccessful) throw IOException("GitHub answered ${it.code}")
            it.body.string()
        }

    /** Nothing is alarming, snoozed or dismissed-but-still-high, glucose isn't close to it, and nobody is using the screen. */
    private suspend fun quiet(): Boolean {
        val alarm = AlarmController.status.value
        return alarm.sounding == null && alarm.state.active.isEmpty() && SystemClock.elapsedRealtime() - lastTouch >= IDLE_MS &&
            glucoseCalm(app.glucose.state.value, app.settingsRepo.settings.first(), System.currentTimeMillis())
    }

    /**
     * The companion compiles HomeDeck over adb while it runs, and asks this before restarting it into the compiled code.
     * Answers [RESTART] at most once per compile.
     */
    fun mayRestart(): Int {
        val info = app.applicationInfo
        // Apps can't list this folder, only open what they can name; and Android gives the file the APK's modified time, so its change time it is.
        val code = File(info.sourceDir).resolveSibling("oat/${File(info.nativeLibraryDir).name}/base.odex")
        val compiled = runCatching { Os.stat(code.path).st_ctime * 1000 }.getOrDefault(0L)
        val started = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
        if (!restartFor(compiled, started, prefs.getLong("restartedFor", 0L))) return NOTHING_NEW
        if (working.isLocked || !runBlocking { quiet() }) return NOT_NOW
        prefs.edit(commit = true) { putLong("restartedFor", compiled) }
        return RESTART
    }

    suspend fun check(quietly: Boolean = false) = work(quietly, "Checking…") {
        val found = json.decodeFromString<Release>(get("$RELEASES/latest")).apk?.takeIf { newer(it.version, current) }
        asset = found
        // An update without its notes is still an update.
        val notes = if (found?.version == state.value.version && state.value.notes.isNotEmpty()) state.value.notes else found?.let { runCatching { whatsNew(json.decodeFromString(get(RELEASES)), current, it.version) }.getOrNull() }
        state.value = UpdateState(found?.version, message = if (found == null && !quietly) "Up to date" else null, notes = notes.orEmpty())
    }

    /** Downloads, checks and installs the update. On success Android stops this process and starts the new version. */
    suspend fun install(byItself: Boolean = false) = work(quietly = false, "Updating…") {
        val apk = asset ?: return@work
        val want = apk.digest?.removePrefix("sha256:") ?: throw IOException("The release has no checksum")
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName) // and Android itself refuses one signed with another key
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                val hash = MessageDigest.getInstance("SHA-256")
                http.newCall(Request.Builder().url(apk.url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("GitHub answered ${response.code}")
                    session.openWrite("homedeck", 0, -1).use { out ->
                        val input = response.body.byteStream()
                        val buffer = ByteArray(65_536)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_APK_BYTES) throw IOException("The download is too large")
                            hash.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                        session.fsync(out)
                    }
                }
                if (hash.digest().joinToString("") { "%02x".format(it) } != want.lowercase()) throw IOException("The download was damaged")
                if (byItself) {
                    if (!quiet()) throw NotNow() // an alarm or a touch since
                    prefs.edit(commit = true) { putString("tried", apk.version) }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(app, id, Intent(app, InstallResultReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private suspend fun work(quietly: Boolean, doing: String, block: suspend () -> Unit) {
        if (!working.tryLock()) return
        try {
            if (!quietly) state.value = state.value.copy(busy = true, message = doing)
            withContext(Dispatchers.IO) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NotNow) {
            state.value = state.value.copy(message = null) // nothing failed: it goes back to waiting
        } catch (e: Exception) {
            Log.w("Updater", doing, e)
            if (!quietly) state.value = state.value.copy(message = "Update failed: ${e.message ?: "no connection"}")
        } finally {
            state.value = state.value.copy(busy = false)
            working.unlock()
        }
    }
}

/** The Show came into use while an update downloaded by itself. */
private class NotNow : Exception()

// What the companion reads as `result=N`; 0 is an older HomeDeck that doesn't know the question.
internal const val RESTART = 1
internal const val NOT_NOW = 2
internal const val NOTHING_NEW = 3

/** Tells the companion whether it may restart HomeDeck into freshly compiled code. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        resultCode = (context.applicationContext as HomeDeckApp).updater.mayRestart()
    }
}

/** How an install went. Success is never seen here: the new version has replaced this process by then. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as HomeDeckApp).updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            // Not device owner: Android asks on the screen.
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            else -> updater.state.value = updater.state.value.copy(
                message = "Update failed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android refused it"}",
            )
        }
    }
}
