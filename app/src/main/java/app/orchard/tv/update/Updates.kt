package app.orchard.tv.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.security.MessageDigest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import app.orchard.tv.R
import org.json.JSONObject
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.edit
import app.orchard.tv.BuildConfig
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.settings.Restricted
import app.orchard.tv.system.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Whether a newer release is out (issues #24, #76). Most owners stay on the version they installed
 * and report bugs fixed long ago. Aerial reads the latest release's tag from the
 * website (reachable in China, unlike GitHub); Control Center then names the new version and says
 * how to update. Automatic download is opt-in; installation always needs a user action. When the owner picks
 * "Download and Install" does Aerial fetch the new APK and hand it to the system installer
 * ([install]).
 *
 * Home and network events check at most every three hours; opening Control Center shortens that
 * to ten minutes. Failed checks retry while Home is in front (#912).
 */
object Updates {
    private const val TAG = "AerialUpdates"
    private const val PREFS = "updates"
    private const val RELEASE_API = "https://api.github.com/repos/Null9797/halo-tv/releases/latest"
    const val RELEASES_PAGE = "https://github.com/Null9797/halo-tv/releases"
    const val WEBSITE = "https://halo-tv.pages.dev"
    private const val SOURCE_ID = "halo-independent-v1"
    internal const val MAX_APK_BYTES = 64L * 1024 * 1024
    private const val CHECK_EVERY_MS = 3 * 60 * 60 * 1000L
    private const val RETRY_MS = 10 * 60 * 1000L

    /**
     * A source that delivers less than [STALL_BYTES] in [STALL_MS] is given up for the next one
     * (issue #390). Any advancing download remains valid, including slow home networks.
     */
    private const val STALL_MS = 60_000L
    private const val STALL_BYTES = 1L
    const val CONTROL_CENTER_MAX_AGE_MS = RETRY_MS

    /** This build's version, e.g. "1.17" (the guard build's "-guard" left off). */
    val current: String = BuildConfig.VERSION_NAME.substringBefore('-')
    val edition: String get() = if (BuildConfig.FLAVOR == "guard") "Guard" else "Standard"
    val buildLabel: String get() = "Halo TV ${BuildConfig.VERSION_NAME} · $edition"
    @Volatile private var lastApkCheck = "not checked"

    /** The newer release's version, or null when this is the latest (or nothing is known yet). */
    var available by mutableStateOf<String?>(null); private set
    private var availableApkUrl: String? = null
    private var mirrorApkUrl: String? = null
    private var expectedSha: String? = null
    private var expectedCode: Long? = null

    /**
     * The latest Halo TV GitHub release notes; empty when no newer release or no body is available.
     */
    var notes by mutableStateOf<List<ReleaseNotes>>(emptyList()); private set

    /** Where an install started from Control Center has got to. */
    var install by mutableStateOf<Install>(Install.Idle); private set
    var downloaded by mutableStateOf(false); private set

    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var lastAttempt = 0L
    var autoDownload by mutableStateOf(false); private set
    private var autoPromptPending = false

    fun chooseAutoDownload(enabled: Boolean) {
        autoDownload = enabled
        prefs.edit { putBoolean("auto_download", enabled) }
        if (enabled) { maybeAutoDownload(); checkIfStale() }
    }

    /** Uses the existing check lifecycle. Never invokes an installer without a user click. */
    private fun maybeAutoDownload() {
        if (!started || !autoDownload || Restricted.active || (install != Install.Idle && install != Install.Failed(Failure.Download)) || awaiting != null) return
        val version = available ?: return
        val url = availableApkUrl ?: return
        val release = Release(version, url, "", mirrorApkUrl, expectedSha, expectedCode)
        val key = "$version:${expectedCode ?: 0}"
        val now = System.currentTimeMillis()
        if (prefs.getString("auto_attempt_key", null) == key && withinUpdateWindow(now, prefs.getLong("auto_attempt_time", 0), 60 * 60_000L)) return
        if (!canInstall(appContext) || LegacyUpdateStorage.needsPermission(appContext)) return
        prefs.edit { putString("auto_attempt_key", key); putLong("auto_attempt_time", now) }
        install = Install.Downloading(0f)
        scope.launch {
            val file = apkFile(appContext)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    validDownload(appContext, file, release)
                        ?: downloadFrom(appContext, file, release, acceptUnlistedTestApk = false)
                }.getOrNull()
            }
            // Validation already ran during cache lookup or download. A newer feed may have
            // arrived meanwhile: the completed APK is ready only for the offer it belongs to.
            if (!isCurrentOffer(release)) {
                downloaded = retainedApkUsable(appContext, file)
                install = Install.Idle
                maybeAutoDownload()
            } else if (result == null) {
                downloaded = retainedApkUsable(appContext, file)
                install = Install.Failed(Failure.Download)
            } else {
                downloaded = true
                install = Install.Ready
                autoPromptPending = true
                promptDownloaded()
            }
        }
    }

    private fun promptDownloaded() {
        if (autoPromptPending && homeInFront && !Restricted.active) {
            autoPromptPending = false
            Toast.makeText(appContext, R.string.halo_auto_update_ready, Toast.LENGTH_LONG).show()
        }
    }


    enum class Check { Idle, Checking, Success, Failed }

    var checkState by mutableStateOf(Check.Idle)
        private set

    fun diagnostics(): String = if (!started) "not initialized" else
        "source=$SOURCE_ID current=$current latest=${prefs.getString("latest", null) ?: "-"} " +
            "checked_at=${prefs.getLong("checked_at", 0)} available=${available ?: "-"} " +
            "edition=$edition installed_signer=${ApkSigners.installed(appContext)} apk_check=$lastApkCheck"

    fun init(context: Context) {
        if (started) return
        started = true
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        app.orchard.tv.announcements.Announcements.init(context, BuildConfig.FLAVOR, current, BuildConfig.VERSION_CODE.toLong())
        autoDownload = prefs.getBoolean("auto_download", false)
        prepareOfferCache(prefs, BuildConfig.FLAVOR)
        availableApkUrl = prefs.getString("apk_url", null)
        mirrorApkUrl = prefs.getString("mirror_url", null)
        expectedSha = prefs.getString("apk_sha", null)
        expectedCode = prefs.getLong("apk_code", 0).takeIf { it > 0 }
        available = prefs.getString("latest", null)?.takeIf { newerRelease(it, expectedCode) }
        loadNotes()
        val cachedRelease = available?.let { v -> availableApkUrl?.let { Release(v, it, "", mirrorApkUrl, expectedSha, expectedCode) } }
        if (cachedRelease != null) scope.launch {
            val valid = withContext(Dispatchers.IO) { runCatching { validDownload(appContext, apkFile(appContext), cachedRelease) != null }.getOrDefault(false) }
            if (valid && install == Install.Idle && isCurrentOffer(cachedRelease)) {
                downloaded = true
                install = Install.Ready
                autoPromptPending = autoDownload
                promptDownloaded()
            }
        }
        // A download left from an install that has since finished or been given up.
        scope.launch(Dispatchers.IO) {
            if (cachedRelease == null) apkFile(context).takeIf {
                System.currentTimeMillis() - it.lastModified() > 7 * 24 * 60 * 60 * 1000L
            }?.delete()
            File(context.cacheDir, "phone-update").listFiles()?.forEach {
                if (System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000L) it.delete()
            }
        }
    }

    internal fun prepareOfferCache(store: SharedPreferences, flavor: String) {
        val sameSource = store.getString("source", null) == SOURCE_ID
        val last = store.getString("latest", null)
        val savedEdition = store.getString("offer_edition", null)
        if (sameSource && savedEdition == flavor) return
        val sameLegacyEdition = sameSource && savedEdition == null && last != null &&
            store.getString("apk_url", null) == "$WEBSITE/updates/HaloTV-$last-$flavor.apk"
        store.edit {
            if (!sameLegacyEdition) {
                remove("latest"); remove("apk_url"); remove("checked_at"); remove("release_body")
                remove("mirror_url"); remove("apk_sha"); remove("apk_code")
                remove("auto_attempt_key"); remove("auto_attempt_time")
            }
            putString("source", SOURCE_ID)
            putString("offer_edition", flavor)
        }
    }

    /**
     * [force]: now, however recently it last looked (ConfigReceiver's check_update). Opening Control
     * Center asks with a shorter [maxAgeMs]: that is where the viewer looks for a new version, and a
     * release out an hour ago was not shown there for hours more (issue #301).
     */
    fun checkIfStale(force: Boolean = false, maxAgeMs: Long = CHECK_EVERY_MS, networkCameUp: Boolean = false) {
        app.orchard.tv.announcements.Announcements.check(force, maxAgeMs, networkCameUp)
        if (!started || checkState == Check.Checking) return
        val now = System.currentTimeMillis()
        if (!force && withinUpdateWindow(now, prefs.getLong("checked_at", 0), maxAgeMs)) return
        if (!force && !networkCameUp && withinUpdateWindow(now, lastAttempt, RETRY_MS)) return
        lastAttempt = now
        checkState = Check.Checking
        scope.launch {
            val fetched = withContext(Dispatchers.IO) {
                runCatching { readWebsiteRelease() }.recoverCatching { readLatestRelease() }
                    .onFailure { Log.w(TAG, "could not check for a new version", it) }
                    .getOrNull()
            }
            if (fetched == null) {
                checkState = Check.Failed
                return@launch
            }
            val latest = fetched.withCachedBuild(prefs.getString("latest", null), expectedSha, expectedCode)
            prefs.edit {
                putString("latest", latest.version)
                putString("apk_url", latest.apkUrl)
                putString("release_body", latest.body)
                putString("mirror_url", latest.mirrorUrl)
                putString("apk_sha", latest.sha256)
                putLong("apk_code", latest.code ?: 0L)
                putLong("checked_at", System.currentTimeMillis())
            }
            if (!isCurrentOffer(latest)) {
                downloaded = false
                autoPromptPending = false
                if (install == Install.Ready) install = Install.Idle
            }
            availableApkUrl = latest.apkUrl
            mirrorApkUrl = latest.mirrorUrl
            expectedSha = latest.sha256
            expectedCode = latest.code
            available = latest.version.takeIf { newerRelease(it, latest.code) }
            loadNotes()
            checkState = Check.Success
            maybeAutoDownload()
        }
    }

    /** Use Halo TV's release description, never the upstream Aerial update feed. */
    fun loadNotes() {
        if (!started) return
        val version = available ?: run { notes = emptyList(); return }
        val body = prefs.getString("release_body", "").orEmpty()
        val lines = body.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("---") }
            .map { it.removePrefix("- ").removePrefix("* ").replace("**", "").trim() }
            .filter { it.isNotBlank() }.take(30).toList()
        notes = if (lines.isEmpty()) emptyList() else listOf(ReleaseNotes(version, lines))
    }

    /** Whether version [a] comes after [b], comparing dotted numbers ("1.10" after "1.9"). */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = Regex("\\d+").findAll(b).mapNotNull { it.value.toIntOrNull() }.toList()
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun newerRelease(version: String, code: Long?) =
        if (code != null) code > BuildConfig.VERSION_CODE && !newer(current, version) else newer(version, current)

    internal data class Release(
        val version: String,
        val apkUrl: String,
        val body: String,
        val mirrorUrl: String? = null,
        val sha256: String? = null,
        val code: Long? = null,
        val packageId: String = BuildConfig.APPLICATION_ID,
    ) {
        /** GitHub supplies a digest but no Android versionCode. Only reuse a code for identical bytes. */
        fun withCachedBuild(versionOnDisk: String?, digest: String?, build: Long?): Release =
            if (code == null && build != null && sha256 != null && sha256 == digest && version == versionOnDisk)
                copy(code = build) else this
    }

    private fun isCurrentOffer(release: Release): Boolean =
        available == release.version && expectedCode == release.code && expectedSha == release.sha256

    private fun readWebsiteRelease(): Release {
        val json = JSONObject(read("$WEBSITE/updates/independent.json"))
        check(json.getInt("schema") == 1)
        val version = json.getString("version")
        check(version.matches(Regex("[0-9]+(\\.[0-9]+){1,3}")))
        val asset = json.getJSONObject("packages").getJSONObject(BuildConfig.FLAVOR)
        val file = "HaloTV-$version-${BuildConfig.FLAVOR}.apk"
        val mirror = asset.optString("github").takeIf {
            it.startsWith("$RELEASES_PAGE/download/") && it.endsWith("/$file")
        }
        val sha = asset.getString("sha256")
        check(sha.matches(Regex("[a-f0-9]{64}")))
        val code = asset.getLong("versionCode").also { check(it > 0) }
        return Release(version, "$WEBSITE/updates/$file", json.optString("notes").take(16_000), mirror, sha, code, BuildConfig.APPLICATION_ID)
    }

    /** Read only the latest stable release and its APK for this installed flavor. */
    private fun readLatestRelease(): Release {
        val json = JSONObject(read(RELEASE_API))
        check(!json.optBoolean("prerelease", false) && !json.optBoolean("draft", false)) { "no stable release" }
        val tag = json.getString("tag_name").removePrefix("v")
        val version = Regex("^\\d+(?:\\.\\d+)*").find(tag)?.value ?: error("invalid release tag: $tag")
        val suffix = "-${BuildConfig.FLAVOR}.apk"
        val assets = json.getJSONArray("assets")
        val candidates = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter {
                val name = it.optString("name")
                (name.startsWith("HaloTV-") || name.startsWith("halotv-")) && name.endsWith(suffix)
            }
        val asset = candidates.firstOrNull() ?: error("release has no APK for ${BuildConfig.FLAVOR}")
        val url = asset.optString("browser_download_url").takeIf { it.startsWith("https://github.com/Null9797/halo-tv/releases/download/") }
            ?: error("invalid APK URL")
        // The metadata fallback must not turn off the website download route: the TV may
        // reach GitHub's API but not its release asset hosts (or vice versa).
        val digest = asset.optString("digest").removePrefix("sha256:")
            .takeIf { it.matches(Regex("[a-f0-9]{64}")) }
        return Release(version, "$WEBSITE/updates/HaloTV-$version-${BuildConfig.FLAVOR}.apk",
            json.optString("body", "").take(16_000), mirrorUrl = url, sha256 = digest,
            packageId = BuildConfig.APPLICATION_ID)
    }

    private fun read(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        LegacyUpdateTls.configure(appContext, c)
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Halo-TV-Updater")
        return try {
            c.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(4096)
                buildString {
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        check(length + count <= 512 * 1024) { "Update manifest too large" }
                        append(buffer, 0, count)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    // ---- Installing the new version from Control Center ----

    sealed interface Install {
        data object Idle : Install
        data class Downloading(val fraction: Float) : Install
        /** A session was submitted; neither a result nor a visible confirmation is known yet. */
        data object Ready : Install
        data object Waiting : Install
        /** The system installer is open; it asks the owner and replaces Aerial, which restarts. */
        data object Opened : Install
        /** Aerial may not install apps yet; the TV's setting for it is open. */
        data object NeedsPermission : Install
        /** Android 6 firmware requires storage access before the APK can be saved. */
        data object NeedsStoragePermission : Install
        data class Failed(val reason: Failure) : Install
    }

    enum class Failure {
        /** Neither the website nor GitHub gave a complete APK. */
        Download,
        /** The TV lets no app hand an APK to its installer, or has no installer to hand it to. */
        Blocked,
        /** This copy is not the official package or not signed with the official key. */
        NotOfficial,
        /** The downloaded APK is no newer than this one (the website not yet updated). */
        NotNewer,
    }

    /** The official package. Copies renamed for one firmware (OPPO, see docs/devices) cannot update from the release. */
    /** Whether this copy can update itself from the release at all. */
    fun canInstall(context: Context): Boolean = context.packageName == BuildConfig.APPLICATION_ID

    /**
     * Downloads this flavor's APK of the latest release and installs it. Android 9 and later, a
     * PackageInstaller session first (installBySession), as only a session can carry the dex
     * metadata that has the system compile Aerial as it installs. Where the session fails, the system
     * installer by ACTION_VIEW, as before Android 9: TCL's verifier (docs/devices/tcl-mt5879-cn.md)
     * passes only installs that go through com.android.packageinstaller, as Dangbei's do, and an
     * ACTION_VIEW on the APK makes the installer itself the one installing. The APK must be this package, signed
     * with this copy's key and no older, or the installer would only fail with a less clear message.
     */
    fun install(context: Context) = beginInstall(context, null)

    /** Explicit fallback for firmware that accepts sessions but never shows a usable installer. */
    fun installCompatible(context: Context) = beginInstall(context, null, compatible = true)


    internal fun installFromPhone(context: Context, upload: File) {
        if (!Restricted.active) beginInstall(context, upload)
    }

    private fun beginInstall(context: Context, upload: File?, compatible: Boolean = false) {
        if (Restricted.active || install is Install.Downloading || (install == Install.Opened && !compatible)) return
        // A second press while the first session's confirmation is awaited (#1004: two sessions).
        if (awaiting != null) return
        val app = context.applicationContext
        if (!canInstall(app)) { install = Install.Failed(Failure.NotOfficial); return }
        if (LegacyUpdateStorage.needsPermission(app)) {
            install = Install.NeedsStoragePermission
            LegacyUpdateStorage.requestPermission(context)
            return
        }
        if (!compatible && Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            // Xiaomi MiTV-MFTR0 has this page; TCL MT5879 does not (tools/install.sh grants it there).
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(settings) }.isSuccess) {
                install = Install.NeedsPermission
                return
            }
            // No page to allow it on (Xiaomi MiTV-MFTP0, Android 9, has only Xiaomi's own settings:
            // "this TV does not let apps install apps", issue #284). Firmware installers often let
            // it through or ask themselves, so the download goes ahead and the installer decides.
            Log.i(TAG, "not allowed to install and no page to allow it on; trying the installer anyway")
        }
        // Take ownership before leaving Main so closing the QR cannot remove a confirmed upload.
        val owned = upload?.let {
            val target = File(it.parentFile, "${it.nameWithoutExtension}-confirmed.apk")
            if (!it.renameTo(target)) {
                install = Install.Failed(Failure.Download)
                return
            }
            target
        }
        val requested = available?.let { version ->
            availableApkUrl?.let { Release(version, it, "", mirrorApkUrl, expectedSha, expectedCode) }
        }
        install = Install.Downloading(0f)
        scope.launch {
            val file = apkFile(app)
            val prepared = withContext(Dispatchers.IO) { runCatching {
                // A download kept from a moment ago, when the owner backed out of the installer.
                if (owned != null) {
                    try {
                        stageApk(file, write = { owned.copyTo(it, overwrite = true) }) { candidate ->
                            installableApk(app, candidate)
                        }
                    } finally {
                        owned.delete()
                    }
                } else if (compatible) {
                    // The staged file may have arrived by phone before the public feed changed.
                    // Recheck its full identity, but never replace it with a different download.
                    installableApk(app, file)
                } else {
                    val release = requested
                    release?.let { validDownload(app, file, it) } ?: downloadFrom(app, file, release)
                }
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                Log.w(TAG, "Could not prepare update", it)
            } }
            val ready = prepared.getOrNull()
            if (owned == null && !compatible && requested != null && !isCurrentOffer(requested)) {
                downloaded = retainedApkUsable(app, file)
                install = Install.Idle
                maybeAutoDownload()
                return@launch
            }
            val failure = when {
                prepared.exceptionOrNull() is UnofficialTestApk -> Failure.NotOfficial
                ready == null -> Failure.Download
                ReleaseIdentity.error(app, ready) != null -> Failure.NotOfficial
                versionCode(ready) < BuildConfig.VERSION_CODE -> Failure.NotNewer
                else -> null
            }
            if (failure != null) {
                Log.w(TAG, "not installing: $failure")
                downloaded = retainedApkUsable(app, file)
                install = Install.Failed(failure)
                return@launch
            }
            downloaded = true
            // Do not launch an installer from the background after a long download.
            if (!homeInFront || Restricted.active) {
                install = Install.Ready
                autoPromptPending = true
                return@launch
            }
            // Persist only a validated update explicitly requested by the viewer, never auto-download
            // or background self-compilation. It survives the process replacement.
            UpdateReturn.noteInstall(app, versionCode(ready!!))
            val opened = if (Build.VERSION.SDK_INT >= 28 && !compatible) installBySession(app, file) else openInstaller(context, app, file)
            if (!opened) install = Install.Failed(Failure.Blocked)
        }
    }

    /**
     * From Android 13 the installer's ACTION_VIEW records the APK as a local file (packageSource 3),
     * and Android then restricts the app's settings (ACCESS_RESTRICTED_SETTINGS deny; seen on the
     * Android 13 TV emulator). On TCL T966D5 (Android 14) Home Guard was off after every update made
     * this way, and stayed on after one pushed by 多屏互动 (issue #723). A session that says where
     * the APK came from is not restricted; the system still asks the owner to confirm. Where the
     * firmware turns the session down, the installer's ACTION_VIEW as before (UpdateResult).
     *
     * The session also carries the new APK's dex metadata (assets/aerial-dm, see app/build.gradle.kts)
     * as aerial.dm, from Android 9: the system then compiles Aerial with its Baseline Profile as it
     * installs (Xiaomi MiTV-MFTR0: status speed-profile, reason install-dm). Without it the update ran
     * uncompiled until the next one, its main thread about twice as slow (docs/PERF-2026-10-30.md).
     * Should a firmware refuse the metadata, the APK alone once more ([withDm]).
     */
    @RequiresApi(28)
    private fun installBySession(app: Context, file: File, withDm: Boolean = true): Boolean = runCatching {
        val dm = if (withDm) dexMetadata(file) else null
        val id = commitSession(app, file, dm, Intent(app, UpdateResult::class.java).putExtra(EXTRA_WITH_DM, dm != null))
        Log.i(TAG, "install session $id committed for ${file.length()} bytes, dex metadata ${dm?.size ?: "none"}")
        DiagLog.i("update: session $id, dex metadata ${dm?.size ?: "none"}")
        // Hisense VIDAA_TV / MT9655 (Android 14, #1162) also accepts sessions without answering.
        // Silent updates need time to install and compile, not the short confirmation deadline.
        val timeout = if (mayInstallSilently(app)) SILENT_INSTALL_TIMEOUT_MS else ANSWER_TIMEOUT_MS
        awaitSession(app, id, timeout, "no answer from session $id")
        true
    }.getOrElse {
        if (withDm) {
            Log.w(TAG, "install session with dex metadata failed; without it", it)
            installBySession(app, file, withDm = false)
        } else {
            Log.w(TAG, "no install session; opening the installer", it)
            openInstaller(app, app, file)
        }
    }

    /**
     * The running APK over itself with its own dex metadata (SelfCompile): no download, the same
     * version. Without the metadata it would be pointless, so no fallback: a failure is only logged.
     * [auto]: nobody asked, so a confirmation page is not put in front of the app being watched.
     */
    @RequiresApi(28)
    internal fun reinstallSelf(app: Context, auto: Boolean) {
        val apk = File(app.applicationInfo.sourceDir)
        val dm = dexMetadata(apk) ?: return
        runCatching {
            val result = Intent(app, UpdateResult::class.java).putExtra(EXTRA_WITH_DM, true)
                .putExtra(EXTRA_SELF, if (auto) SELF_AUTO else SELF_ASKED)
            val id = commitSession(app, apk, dm, result)
            Log.i(TAG, "self compile: session $id committed, dex metadata ${dm.size}")
        }.onFailure {
            Log.w(TAG, "self compile: no session", it)
            DiagLog.i("self compile: no session (${it.javaClass.simpleName}: ${it.message})")
        }
    }

    /** Writes [file] (and [dm] beside it) into a new install session and commits it; returns its id. */
    @RequiresApi(28)
    private fun commitSession(app: Context, file: File, dm: ByteArray?, result: Intent): Int {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            val target = verify(app, file)?.packageName ?: error("Unreadable install identity")
            setAppPackageName(target)
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER)
            // Android 12 and later let an app update itself without the confirmation page, which some
            // firmwares do not have (Xiaomi MiTV-MFTR0: no CONFIRM_INSTALL activity, so the session
            // gave way to the installer's ACTION_VIEW and its dex metadata was lost). The owner has
            // just picked "Download and Install". Where the system still wants a confirmation, it
            // answers STATUS_PENDING_USER_ACTION as before.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(if (target == app.packageName) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                file.inputStream().use { input ->
                    session.openWrite("aerial.apk", 0, file.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                if (dm != null) session.openWrite("aerial.dm", 0, dm.size.toLong()).use { out ->
                    out.write(dm)
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                if (result.getIntExtra(EXTRA_SELF, 0) != SELF_AUTO) GuardSetup.noteInstallerOpened(app)
                session.commit(PendingIntent.getBroadcast(app, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
        return id
    }

    /** This APK's own dex metadata for this Android, or null (SelfCompile). */
    internal fun ownDexMetadata(context: Context): ByteArray? = dexMetadata(File(context.applicationInfo.sourceDir))

    /**
     * The dex metadata the build put in [apk] for this Android (28.dm for 9 to 11, 31.dm from 12),
     * or null: an APK from before 1.72, or one that cannot be read.
     */
    private fun dexMetadata(apk: File): ByteArray? = runCatching {
        val name = if (Build.VERSION.SDK_INT >= 31) "assets/aerial-dm/31.dm" else "assets/aerial-dm/28.dm"
        java.util.zip.ZipFile(apk).use { zip -> zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } } }
    }.getOrNull()

    private const val EXTRA_WITH_DM = "app.orchard.tv.update.WITH_DM"
    private const val EXTRA_SELF = "app.orchard.tv.update.SELF"
    private const val SELF_ASKED = 1
    private const val SELF_AUTO = 2

    /**
     * The update's session while its answer or confirmation page is awaited, else null. Hisense VIDAA_TV
     * (Android 9, Amlogic T963, issue #1004) took the session and then showed nothing: no answer
     * in the log, no confirmation page, Home never paused. Before 1.72 the installer's ACTION_VIEW
     * worked there. So a session whose page does not come up in time is abandoned for it.
     */
    private var awaiting: Awaiting? = null
    private class Awaiting(val app: Context, val id: Int, val confirmation: Boolean, val showConfirmation: Runnable?) {
        var leftAt = 0L
        var homeLeft = false
        var timedOut = false
        lateinit var check: Runnable
    }
    private var homeInFront = false
    private val main by lazy { Handler(Looper.getMainLooper()) }
    /** Sessions given up on: their answers, should they still come, are ignored. */
    private val abandoned = mutableSetOf<Int>()

    /** From the commit to the system's answer; it comes within a second on the TVs at hand. */
    private const val ANSWER_TIMEOUT_MS = 8_000L
    /** Android 12+ may compile and replace the app without any intermediate answer or page. */
    private const val SILENT_INSTALL_TIMEOUT_MS = 120_000L
    /**
     * Whether Android may install the update without asking: from 12, and only for the app that
     * installed Aerial last (USER_ACTION_NOT_REQUIRED). Installed by adb (#1162's Hisense: none) or
     * by the system installer, it always asks, and an answer is due as soon as before 12.
     */
    private fun mayInstallSilently(app: Context): Boolean = Build.VERSION.SDK_INT >= 31 && runCatching {
        app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName == app.packageName
    }.getOrDefault(true)

    /** From starting the confirmation page to Home pausing beneath it. */
    private const val CONFIRM_TIMEOUT_MS = 4_000L
    // Aerial 1.95: some TV installers crash their session confirmation activity at once.
    private const val PAGE_DIED_MS = 1_500L
    private const val ANSWER_AFTER_RETURN_MS = 1_500L

    /** Wait for an answer, or for a requested confirmation page to pause Home. */
    private fun awaitSession(
        app: Context, id: Int, ms: Long, why: String,
        confirmation: Boolean = false, showConfirmation: Runnable? = null,
    ) {
        awaiting?.let { main.removeCallbacks(it.check) }
        val a = Awaiting(app, id, confirmation, showConfirmation)
        a.check = Runnable {
            if (awaiting !== a || (a.confirmation && a.homeLeft)) return@Runnable
            a.timedOut = true
            // Do not open an installer over another app or while the TV is asleep.
            if (homeInFront) giveUpOnSession(app, id, why)
        }
        awaiting = a
        install = Install.Waiting
        // A confirmation requested while away is opened on resume; its timer starts then.
        if (showConfirmation == null) main.postDelayed(a.check, ms)
    }

    private fun stopAwaiting(id: Int) {
        val a = awaiting?.takeIf { it.id == id } ?: return
        main.removeCallbacks(a.check)
        awaiting = null
    }

    private fun giveUpOnSession(app: Context, id: Int, why: String) {
        stopAwaiting(id)
        abandoned += id
        runCatching { app.packageManager.packageInstaller.abandonSession(id) }
        Log.w(TAG, "$why; abandoned, opening the installer")
        DiagLog.i("update: $why; abandoned, installer")
        val file = apkFile(app)
        if (!file.isFile || !openInstaller(app, app, file)) install = Install.Failed(Failure.Blocked)
    }

    /** The session's answer (UpdateResult): the owner's confirmation, or the installer instead. */
    internal fun onSessionResult(context: Context, intent: Intent) {
        val app = context.applicationContext
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val self = intent.getIntExtra(EXTRA_SELF, 0)
        if (self != 0) return onSelfResult(app, intent, status, auto = self == SELF_AUTO)
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id in abandoned) {
            Log.i(TAG, "session $id answered ($status) after it was given up")
            return
        }
        stopAwaiting(id)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm == null) return giveUpOnSession(app, id, "session $id asks to confirm but has no page")
                if (homeInFront) openConfirmation(app, id, confirm)
                else awaitSession(
                    app, id, CONFIRM_TIMEOUT_MS, "confirmation page of session $id did not come up",
                    confirmation = true, showConfirmation = Runnable { openConfirmation(app, id, confirm) },
                )
            }
            PackageInstaller.STATUS_SUCCESS -> {
                install = Install.Idle
                UpdateReturn.returnHome(app)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Log.i(TAG, "update not confirmed")
                UpdateReturn.cancel(app)
                install = Install.Idle
            }
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                val file = apkFile(app)
                // A firmware that turns the dex metadata down (INSTALL_FAILED_BAD_DEX_METADATA):
                // the APK alone in a new session.
                if (intent.getBooleanExtra(EXTRA_WITH_DM, false) && message.orEmpty().contains("DEX_METADATA", ignoreCase = true) &&
                    Build.VERSION.SDK_INT >= 28 && file.isFile
                ) {
                    Log.w(TAG, "install session refused the dex metadata ($message); without it")
                    if (installBySession(app, file, withDm = false)) return
                }
                Log.w(TAG, "install session failed ($status, $message); opening the installer")
                DiagLog.i("update: session failed ($status, $message); installer")
                if (!file.isFile || !openInstaller(app, app, file)) install = Install.Failed(Failure.Blocked)
            }
        }
    }

    private fun openConfirmation(app: Context, id: Int, confirm: Intent) {
        runCatching { app.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onSuccess {
            DiagLog.i("update: session $id asks to confirm; page started")
            awaitSession(app, id, CONFIRM_TIMEOUT_MS, "confirmation page of session $id did not come up", confirmation = true)
        }.onFailure {
            // Some Android 13+ firmware has no CONFIRM_INSTALL page but accepts ACTION_VIEW (#827).
            Log.w(TAG, "could not ask to confirm the update; opening the installer", it)
            giveUpOnSession(app, id, "session $id has no confirmation page (${it.javaClass.simpleName})")
        }
    }

    /** The answer to [reinstallSelf]: never the installer by ACTION_VIEW, which would carry no metadata. */
    private fun onSelfResult(app: Context, intent: Intent, status: Int, auto: Boolean) {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        // Arrives in the new process, once the replace is done.
        if (status == PackageInstaller.STATUS_SUCCESS) {
            DiagLog.i("self compile: installed")
            return
        }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && !auto) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirm != null && runCatching { app.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && id >= 0) runCatching { app.packageManager.packageInstaller.abandonSession(id) }
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.w(TAG, "self compile: not installed ($status, $message)")
        DiagLog.i("self compile: not installed ($status, $message)")
    }

    /** Resume failed checks; if the installer closed without replacing Aerial, reset its button. */
    fun onHomeResumed() {
        homeInFront = true
        promptDownloaded()
        maybeAutoDownload()
        if (install == Install.Opened) install = Install.Idle
        awaiting?.let {
            // Only returning from a requested confirmation releases the session's button.
            // Visiting another app while awaiting an answer must not forget the update.
            if (it.showConfirmation != null) it.showConfirmation.run()
            else if (it.confirmation && it.homeLeft) {
                if (SystemClock.elapsedRealtime() - it.leftAt < PAGE_DIED_MS) {
                    main.postDelayed({
                        // A real Cancel/Success callback wins over this bounded fallback.
                        if (awaiting === it) giveUpOnSession(it.app, it.id, "confirmation page of session ${it.id} closed at once")
                    }, ANSWER_AFTER_RETURN_MS)
                } else stopAwaiting(it.id)
            }
            else if (it.timedOut) it.check.run()
        }
    }

    fun onHomePaused() {
        homeInFront = false
        awaiting?.takeIf { it.confirmation }?.let {
            if (!it.homeLeft) it.leftAt = SystemClock.elapsedRealtime()
            it.homeLeft = true
            install = Install.Opened
        }
    }

    /** Back to the button, when the update page is left. */
    fun resetInstall() {
        if (awaiting == null && install !is Install.Downloading && install != Install.Ready) install = Install.Idle
    }

    private fun apkFile(context: Context): File {
        // Android 5 and 6 installers read a file:// URI, so there the APK sits where they can read it.
        val dir = if (Build.VERSION.SDK_INT >= 24) context.cacheDir else context.externalCacheDir ?: context.cacheDir
        return File(File(dir, "updates"), "aerial.apk")
    }

    /**
     * For testing the whole update on a TV before a release (ConfigReceiver's update_test): the APK
     * pushed to Android/data/app.orchard.tv/files/update-test.apk stands in for the download.
     */
    @Volatile var testApk: File? = null

    private class UnofficialTestApk : Exception()

    /** The website first (reachable in China), then GitHub. A failed mirror leaves the ready file alone. */
    internal suspend fun downloadFrom(
        context: Context, file: File, release: Release?, acceptUnlistedTestApk: Boolean = true,
    ): PackageInfo? {
        testApk?.takeIf { it.isFile }?.let { test ->
            return stageApk(file, release, write = { test.copyTo(it, overwrite = true) }) { candidate ->
                if (acceptUnlistedTestApk) verify(context, candidate)?.also {
                    if (ReleaseIdentity.error(context, it) != null) throw UnofficialTestApk()
                } else release?.let { validDownload(context, candidate, it) }
            }
        }
        if (release == null) return null
        for (url in listOfNotNull(release.apkUrl, release.mirrorUrl).distinct()) {
            try {
                return stageApk(file, release, write = { candidate ->
                    ResumableDownload.fetch(
                        url = url, part = candidate, maxBytes = MAX_APK_BYTES,
                        stallMs = STALL_MS, stallBytes = STALL_BYTES,
                        now = { SystemClock.elapsedRealtime() },
                        configure = { LegacyUpdateTls.configure(context, it) },
                        progress = { percent -> withContext(Dispatchers.Main) { install = Install.Downloading(percent / 100f) } },
                    )
                }) { candidate -> validDownload(context, candidate, release) ?: error("APK validation failed") }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update download failed from ${URL(url).host}", e)
            }
        }
        return null
    }

    /** All writers own Install.Downloading. Keep a parseable .apk suffix until same-directory rename. */
    private suspend inline fun stageApk(
        file: File, offer: Release? = null, write: (File) -> Unit, validate: (File) -> PackageInfo?,
    ): PackageInfo? {
        val directory = checkNotNull(file.parentFile)
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create update directory: $directory" }
        val candidate = File(directory, "incoming.apk")
        try {
            write(candidate)
            val info = validate(candidate) ?: return null
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (Build.VERSION.SDK_INT < 24) candidate.setReadable(true, false)
            val replace = {
                check(candidate.renameTo(file)) { "Cannot replace the downloaded APK" }
                info
            }
            // Feed changes run on Main. Only the final comparison and rename share that turn.
            return if (offer == null) replace() else withContext(Dispatchers.Main.immediate) {
                if (isCurrentOffer(offer)) replace() else null
            }
        } finally {
            candidate.delete()
        }
    }

    private fun installableApk(context: Context, file: File): PackageInfo? =
        verify(context, file)?.takeIf { validatePhoneApk(context, file, it).error == null }

    private suspend fun retainedApkUsable(context: Context, file: File): Boolean =
        withContext(Dispatchers.IO) { runCatching { installableApk(context, file) != null }.getOrDefault(false) }

    private fun validDownload(context: Context, file: File, release: Release): PackageInfo? {
        val info = verify(context, file) ?: return null
        if (info.packageName != release.packageId || validatePhoneApk(context, file, info).error != null ||
            info.versionName?.substringBefore('-') != release.version ||
            release.code?.let { versionCode(info) != it } == true ||
            release.sha256?.let { sha256(file) != it } == true) return null
        return info
    }

    internal data class ApkCheck(val version: String? = null, val error: String? = null)

    internal fun validatePhoneApk(context: Context, file: File): ApkCheck =
        validatePhoneApk(context, file, verify(context, file))

    private fun validatePhoneApk(context: Context, file: File, info: PackageInfo?): ApkCheck {
        if (info == null || !file.isFile) return ApkCheck(error = "wrong_app")
        val error = ReleaseIdentity.error(context, info)
        lastApkCheck = "package=${info.packageName} edition=${BuildConfig.FLAVOR} code=${versionCode(info)} result=${error ?: "accepted"}"
        Log.i(TAG, "APK validation: $lastApkCheck")
        if (error != null) return ApkCheck(error = error)
        val version = info.versionName?.takeIf { it.matches(Regex("[0-9]+(\\.[0-9]+){1,3}(-[a-zA-Z0-9.-]+)?")) }
            ?: return ApkCheck(error = "wrong_app")
        return ApkCheck(version)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }

    /** The APK's package info when it parses as this package, else null. */
    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File): PackageInfo? {
        if (!file.isFile) return null
        val info = ApkSigners.read { flags ->
            context.packageManager.getPackageArchiveInfo(file.path, flags or PackageManager.GET_META_DATA)
        } ?: return null
        return info.takeIf { it.packageName == context.packageName }
    }

    /** Missing signing data is never permission to install. */
    private fun sameSigner(context: Context, apk: PackageInfo): Boolean {
        val incoming = ApkSigners.current(apk) ?: return false
        return incoming == ApkSigners.installed(context)
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    private fun openInstaller(context: Context, app: Context, file: File): Boolean {
        return runCatching {
            val uri = if (Build.VERSION.SDK_INT >= 24) FileProvider.getUriForFile(app, "${app.packageName}.files", file)
                else Uri.fromFile(file)
            GuardSetup.noteInstallerOpened(app)
            for (intent in installerIntents(uri)) {
                if (runCatching { context.startActivity(intent) }.isSuccess) {
                    install = Install.Opened
                    Log.i(TAG, "installer opened for ${file.length()} bytes")
                    return@runCatching true
                }
            }
            false
        }.onFailure { Log.w(TAG, "could not share APK with installer", it) }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    internal fun installerIntents(uri: Uri): List<Intent> =
        listOf(Intent.ACTION_VIEW, Intent.ACTION_INSTALL_PACKAGE).map { action ->
            Intent(action).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply { clipData = android.content.ClipData.newRawUri("HaloTV update", uri) }
        }
}
