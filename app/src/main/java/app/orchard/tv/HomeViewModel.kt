package app.orchard.tv

import android.app.Application
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.orchard.tv.apps.AppCatalog
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.AppNames
import app.orchard.tv.apps.LayoutOps
import app.orchard.tv.apps.CustomIcons
import app.orchard.tv.apps.IconLibrary
import app.orchard.tv.apps.SourceLooks
import app.orchard.tv.apps.FOLDER_KEY_PREFIX
import app.orchard.tv.apps.SOURCE_KEY_PREFIX
import app.orchard.tv.apps.LayoutStore
import app.orchard.tv.apps.TileArt
import app.orchard.tv.apps.TileArtFactory
import app.orchard.tv.apps.folderEntry
import app.orchard.tv.apps.sourceEntry
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.DesktopShortcut
import app.orchard.tv.settings.Restricted
import app.orchard.tv.settings.RestrictedKind
import app.orchard.tv.guard.KidsWatch
import app.orchard.tv.system.XgimiBoost
import app.orchard.tv.system.Brightness
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.HomeStatus
import app.orchard.tv.system.NetworkStatus
import app.orchard.tv.system.SourceKind
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.BackgroundCleaner
import app.orchard.tv.system.LaunchFallback
import app.orchard.tv.system.TvSource
import app.orchard.tv.system.VolumeStatus
import app.orchard.tv.ui.home.PinMode
import app.orchard.tv.ui.home.ScreensaverSkips
import app.orchard.tv.ui.home.TileFaces
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.canvasDensity
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A brightness poll closer than this to a step is stale: the light engine applies the write meanwhile. */
private const val POLL_QUIET_MS = 400L

sealed interface Overlay {
    data object None : Overlay
    data class Support(val startInFeedback: Boolean = false) : Overlay
    data class Announcement(val notice: app.orchard.tv.announcements.RemoteAnnouncement) : Overlay
    data class ControlCenter(
        val page: CcPage = CcPage.Main,
        val focusSupport: Boolean = false,
        val inputsFromDesktop: Boolean = false,
        val focusInputSettings: Boolean = false,
        val focusSettings: Boolean = false,
    ) : Overlay {
        fun back(): Overlay = when (page) {
            CcPage.Main -> None
            CcPage.Inputs -> if (inputsFromDesktop) None else copy(page = CcPage.Main, focusInputSettings = false)
            CcPage.InputSettings -> copy(page = CcPage.Inputs, focusInputSettings = true)
            CcPage.Update, CcPage.Setup -> copy(page = CcPage.Main)
        }
    }
    data object Power : Overlay
    /** [inFolder]: the menu was opened inside that folder, and closes back to it. */
    data class AppMenu(val key: String, val anchor: Rect, val inFolder: String? = null) : Overlay
    data class Folder(val id: String) : Overlay
    data object HiddenApps : Overlay
    data class Wallpaper(val focusHiddenApps: Boolean = false) : Overlay
    /** Each entry starts a new wallpaper session, even when its destination is the same. */
    class WallpaperPicker(val localVideos: Boolean? = null) : Overlay {
        val initialCategory: Int get() = if (localVideos == true) 1 else 0
    }
    data class Pin(val mode: PinMode, val fixedFrost: Boolean = false, val cancelTo: Overlay = None, val onDone: () -> Unit) : Overlay
    /** Setting up Kids and Elders mode (Restricted), from Personalize. */
    data object Kids : Overlay
}

enum class CcPage { Main, Inputs, InputSettings, Update, Setup }

/**
 * Tiles a cold start reads whole before showing Home (two rows and a half, as many as can show);
 * see AppCatalog.load.
 */
private const val LEADING_TILES = 13

/** Time since boot at which the app list is looked at again; see HomeViewModel.catchUpAfterBoot. */
private val BOOT_CATCH_UP_MS = listOf(60_000L, 180_000L)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()
    private val store = LayoutStore(app)
    private var all: List<AppEntry> = emptyList()

    var apps by mutableStateOf<List<AppEntry>>(emptyList()); private set
    var hiddenApps by mutableStateOf<List<AppEntry>>(emptyList()); private set

    /**
     * Every tile Kids and Elders mode can show, in the owner's Home order: Home's apps with each
     * folder's in its place, the hidden apps, then the inputs not pinned to Home. Only filled while
     * the mode is on or being set up.
     */
    var kidsCandidates by mutableStateOf<List<AppEntry>>(emptyList()); private set

    /** Each folder's apps, by folder id, in the folder's order. */
    var folderApps by mutableStateOf<Map<String, List<AppEntry>>>(emptyMap()); private set

    /** A folder's tile picture with the apps it was made from, so it is redrawn only when they change. */
    private val folderArt = HashMap<String, Pair<List<TileArt>, TileArt>>()
    var loaded by mutableStateOf(false); private set

    // Retain setup progress while system permission pages temporarily dispose Control Center.
    internal var guardSetupGuided by mutableStateOf(false)
    internal var guardSetupVisited by mutableStateOf(emptySet<app.orchard.tv.guard.GuardActivation.Step>())
    var overlay by mutableStateOf<Overlay>(Overlay.None)
    var movingKey by mutableStateOf<String?>(null); private set
    /** The folder [movingKey] is being moved inside; null when it moves on Home. */
    var movingInFolder by mutableStateOf<String?>(null); private set

    var network by mutableStateOf(NetworkStatus()); private set
    var volume by mutableStateOf(VolumeStatus()); private set
    var sources by mutableStateOf<List<TvSource>>(emptyList()); private set
    /** [sources] without the ones the owner took out of the list (AerialSettings.hiddenSources). */
    val shownSources: List<TvSource> get() = sources.filter { it.id !in AerialSettings.hiddenSources }
    var homeStatus by mutableStateOf(HomeStatus.NotDefault); private set

    /** Panel brightness 0..1, or null when Aerial cannot change it on this TV. */
    var brightness by mutableStateOf<Float?>(null); private set
    var brightnessBoost by mutableStateOf<Boolean?>(null); private set

    /**
     * When the Control Center row last took a step (uptime ms). The light engine reports the new
     * level a moment after the write, so a poll that runs in between must not put the previous step
     * back on screen.
     */
    private var brightnessActedAt = 0L

    /**
     * Levels the row asked for, newest kept: between the repeats of a held key the engine only needs
     * the level it is to end on. Written off the main thread, in order.
     */
    private val brightnessSteps = Channel<Int>(Channel.CONFLATED)

    /** XGIMI's light engine steps its own levels; every other TV steps the panel in percent. */
    private val xgimiBrightness by lazy { SystemProbe.hasXgimiBrightness }

    /**
     * Set when Home is pressed: go back to the top row. Done once the window has focus again,
     * since a focus request made while another app is in front is lost.
     */
    var homeResetPending by mutableStateOf(false)

    /** When a key, a touch or coming back to the front last reset the idle timer (uptime ms). */
    var lastInputAt by mutableLongStateOf(0L)

    /** Home is the resumed activity: the aerial wallpaper only moves while it is. */
    var resumed by mutableStateOf(false)

    /** A translucent system dialog paused Home; keep its paused frame until ON_STOP or resume. */
    var wallpaperTransientPause by mutableStateOf(false)

    /**
     * Paused only by Home's bounce on Xiaomi (HomeGuardService.backOnPause), and being brought
     * straight back: the wallpaper's film plays on as if still resumed. Let go, it left the window
     * black where the film showed through until Aerial was back 150 ms later, and then started over
     * (MiTV-MFTR0, Android 14).
     */
    var homeBounce by mutableStateOf(false)

    /**
     * The screen is off with Home still resumed: some firmwares go to standby without pausing the
     * activity. The wallpaper's film stops then, as it would in an app: a film without sound keeps
     * time by elapsedRealtime, which counts the sleep, and after a night in standby it woke 15.9 h
     * into a video of a few minutes and every frame was dropped as late (Hisense VIDAA_TV T963D4,
     * Android 11, issue #1789, the reporter's log).
     */
    var screenOff by mutableStateOf(false)

    /** In front for the wallpaper's film: resumed, or only bouncing off Home (homeBounce). */
    val filmFront: Boolean get() = resumed || homeBounce

    /** Aerial's screensaver is up (see MainActivity's idle timer). */
    var screensaverVisible by mutableStateOf(false)
    val screensaverSkips = ScreensaverSkips()

    /** The phone page's arranging: the tile menu's steps, without the focus moves that go with them on the TV. */
    // Declared before init, which hands it to AppCatalog.
    private val layoutOps: LayoutOps = object : LayoutOps {
        override fun move(key: String, target: String) { store.move(key, target); arrange() }
        override fun moveInFolder(key: String, target: String) { store.moveInFolder(key, target); arrange() }
        override fun hide(key: String) = this@HomeViewModel.hide(key)
        override fun unhide(key: String) = this@HomeViewModel.unhide(key)
        override fun toFolder(key: String, id: String?) { putInFolder(key, id) }
        override fun outOfFolder(key: String) = takeOutOfFolder(key)
        override fun ungroup(id: String) = this@HomeViewModel.ungroup(id)
    }

    private var loadJob: Job? = null
    private var sourceJob: Job? = null
    private var sourceProbe = 0L
    private var sourcesReadAt = Long.MIN_VALUE / 2
    private var systemJob: Job? = null
    private var packageCheckJob: Job? = null
    private var networkJob: Job? = null

    /** A tile picture set or removed from the phone page; see CustomIcons.onChange; before init, which registers it. */
    private val customIconsChanged: () -> Unit = {
        DiagLog.i("custom icons changed; reloading Home")
        reload()
    }

    init {
        AppCatalog.renameFolder = ::renameFolder
        AppCatalog.pinSource = ::pinSourceById
        AppCatalog.layout = layoutOps
        reload()
        // The light engine is written off the main thread: a held key repeats every few tens of ms,
        // and doing the HAL call on the key's own thread left the row lagging behind the picture.
        viewModelScope.launch(Dispatchers.Default) {
            for (level in brightnessSteps) SystemProbe.setXgimiBrightnessLevel(level)
        }
        // A tile picture set or removed from the phone page.
        CustomIcons.onChange(customIconsChanged)
        // Library pictures that arrived, or the library turned on or off.
        viewModelScope.launch { snapshotFlow { IconLibrary.version }.drop(1).collect { reload() } }
        offerSetupOnce()
        // An input's device or name, chosen from its tile's menu or the phone page.
        viewModelScope.launch { snapshotFlow { SourceLooks.all }.drop(1).collect { if (loaded) arrange() } }
        // An app renamed on the phone page.
        viewModelScope.launch { snapshotFlow { AppNames.all }.drop(1).collect { if (loaded) arrange() } }
        viewModelScope.launch { snapshotFlow { AerialSettings.previewApps }.drop(1).collect { if (loaded) arrange() } }
        // Into or out of Kids and Elders mode, or its tiles chosen: another Home.
        viewModelScope.launch {
            snapshotFlow { listOf(Restricted.active, Restricted.enabled, Restricted.allowed, overlay == Overlay.Kids, AerialSettings.pinSet) }.drop(1).collect {
                if (loaded) { arrange(); prepareFaces() }
            }
        }
        // What the mode keeps away or warns of, said at the top of Home.
        viewModelScope.launch {
            snapshotFlow { Restricted.blocked }.drop(1).collect { b ->
                if (b != null) notify(context.getString(R.string.kids_blocked, b.first), Glyph.Kids)
            }
        }
        viewModelScope.launch { snapshotFlow { Restricted.warning }.drop(1).collect { w -> if (w != null) notify(w.first, Glyph.Kids) } }
        // Another number of apps a row: the artwork again if four a row wants it larger, else
        // every face at the new size, before the tiles draw them.
        viewModelScope.launch {
            snapshotFlow { AerialSettings.homeColumns }.drop(1).collect {
                if (TileArtFactory.fitColumns()) reload() else if (loaded) prepareFaces()
            }
        }
        viewModelScope.launch {
            // Existing artwork has headroom for the 10% enlargement. Only rebuild faces;
            // do not rescan installed apps or reload icon-library artwork on each size choice.
            snapshotFlow { AerialSettings.compactDockCorners to AerialSettings.dockSize }.drop(1).collect {
                if (loaded) prepareFaces()
            }
        }
    }

    /**
     * Installed from the APK alone (issue #213): nothing granted Aerial what install.sh does, and
     * Home is still the stock launcher. Control Center's setup page says how to finish, once, a
     * few seconds in, when Home Guard would have bound if it were on.
     */
    fun offerSetupOnce() {
        val prefs = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("setup_offered", false)) return
        viewModelScope.launch {
            delay(4_000)
            if (prefs.getBoolean("setup_offered", false)) return@launch
            // The new-install guide explains these choices first; never place a setup sheet
            // behind it, where it would appear unexpectedly on completion.
            if (app.orchard.tv.ui.home.FirstRunGuideStore.shouldShow(context)) return@launch
            val granted = context.checkCallingOrSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val status = SystemProbe.homeStatus(context)
            if (status == HomeStatus.NotDefault && !granted && (overlay != Overlay.None || screensaverVisible)) return@launch
            prefs.edit().putBoolean("setup_offered", true).apply()
            if (status == HomeStatus.NotDefault && !granted) overlay = Overlay.ControlCenter(CcPage.Setup)
        }
    }

    /** PackageManager's change counter when the list was last loaded (Android 8+). */
    private var packagesSeen = 0

    /**
     * Apps installed or removed while Aerial was in the background (from an app store in front)
     * send no broadcast Aerial hears: it listens only while started. Catch up when Home comes back
     * (issue #55). Before Android 8 there is no change counter; the reload is cheap, tiles are cached.
     */
    fun reloadIfPackagesChanged() {
        if (!loaded || loadJob?.isActive == true || packageCheckJob?.isActive == true) return
        packageCheckJob = viewModelScope.launch {
            val changed = withContext(Dispatchers.IO) {
                Build.VERSION.SDK_INT < 26 || runCatching {
                    context.packageManager.getChangedPackages(packagesSeen) != null
                }.getOrDefault(true)
            }
            if (changed && loadJob?.isActive != true) reload()
        }
    }

    fun reload() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val ctx = context
            if (Build.VERSION.SDK_INT >= 26) packagesSeen = withContext(Dispatchers.IO) {
                runCatching { ctx.packageManager.getChangedPackages(0)?.sequenceNumber }.getOrNull() ?: packagesSeen
            }
            val started = SystemClock.uptimeMillis()
            // The inputs are probed while the apps load: one after the other, a cold start waited
            // for both in turn (0.1-0.8 s more on the TVs in issues #452, #454, #537).
            val probe = ++sourceProbe
            val probing = async(Dispatchers.Default) { SystemProbe.sources(ctx) }
            // A cold start reads only the first rows' tiles whole; the rest follow just after.
            val first: ((Set<String>) -> Set<String>)? = if (loaded) null else { installed -> store.leading(LEADING_TILES, installed) }
            all = AppCatalog.load(ctx, first)
            // Where it went: waiting for a thread, the package queries, the tiles, then waiting for
            // the main thread (busy with Home's first frames on a cold start).
            val (from, queried, done) = AppCatalog.lastTiming
            val now = SystemClock.uptimeMillis()
            DiagLog.i("${all.size} apps in ${now - started} ms (wait ${from - started}, queries ${queried - from}, " +
                "tiles ${done - queried}, main ${now - done})")
            val found = probing.await()
            if (probe == sourceProbe || sources.isEmpty()) updateSources(found)
            arrange()
            prepareFaces()
            val wasLoaded = loaded
            if (!wasLoaded) {
                DiagLog.i("Home loaded: ${apps.size} tiles, ${sources.size} inputs, ${SystemClock.uptimeMillis() - started} ms")
                catchUpAfterBoot()
            }
            loaded = true
            // Counted from this load's own list: a second Home (the guard starting MainActivity
            // again just after a cold start, Xiaomi MiTV-MFTR0) loads at the same time, and a count
            // kept in AppCatalog was cleared by the other one's second pass, leaving this Home's
            // placeholders on screen for good.
            val waiting = all.count { it.art.placeholder }
            if (waiting > 0) {
                val rest = SystemClock.uptimeMillis()
                all = AppCatalog.load(ctx)
                arrange()
                prepareFaces()
                DiagLog.i("$waiting more tiles in ${SystemClock.uptimeMillis() - rest} ms")
            }
            refreshIconLibrary()
        }
    }

    /** Ready-made pictures for the apps just loaded, in the background; Home reloads when some arrive. */
    private fun refreshIconLibrary() {
        val installed = all.mapTo(HashSet()) { it.packageName }
        viewModelScope.launch {
            if (IconLibrary.refresh(installed)) IconLibrary.changed()
        }
    }

    private suspend fun prepareFaces(entries: List<AppEntry>, focused: Boolean = false) {
        val dm = context.resources.displayMetrics
        withContext(Dispatchers.Default) {
            TileFaces.prepare(entries.map { it.art }.filterNot { it.placeholder }, dm.widthPixels, canvasDensity(dm), focused)
        }
    }

    private var facesJob: Job? = null

    /**
     * The tiles' faces, in the background: made on each tile's first draw, the whole grid's held up
     * the main thread at once (see TileFaces). Then the top row's faces at the focused size, which a
     * tile otherwise makes the first time it is focused, on the main thread.
     */
    private fun prepareFaces() {
        val shown = apps + folderApps.values.flatten()
        val row = apps.take(AerialSettings.homeColumns)
        facesJob?.cancel()
        facesJob = viewModelScope.launch {
            val started = SystemClock.uptimeMillis()
            prepareFaces(shown)
            DiagLog.i("tile faces in ${SystemClock.uptimeMillis() - started} ms")
            delay(1_000)
            prepareFaces(row, focused = true)
        }
    }

    /**
     * Taking over early in a boot, Aerial can list the apps before the system has registered them
     * all, and apps that were already installed send no broadcast later: the missing ones stayed
     * missing until Aerial restarted (Konka LED60R1, issue #394; old Konka on Android 5.1, #170).
     * Looks again a minute and three minutes into the boot, and changes Home only if the list did.
     */
    private fun catchUpAfterBoot() {
        if (SystemClock.elapsedRealtime() >= BOOT_CATCH_UP_MS.last()) return
        viewModelScope.launch {
            for (at in BOOT_CATCH_UP_MS) {
                val wait = at - SystemClock.elapsedRealtime()
                if (wait <= 0) continue
                delay(wait)
                val again = AppCatalog.load(context)
                if (again.map { it.key }.toSet() == all.map { it.key }.toSet()) continue
                DiagLog.i("${again.size - all.size} more apps a while into the boot")
                all = again
                arrange()
            }
        }
    }

    private fun arrange() {
        // Pinned TV inputs share the grid, order and hiding with the apps.
        val pinned = shownSources.filter { it.id in AerialSettings.pinnedSources }.map { sourceEntry(context, it) }
        AppCatalog.pinnedSources = pinned
        AppCatalog.sources = shownSources
        // The inputs Android itself lists can play behind Home through a TvView; the ones Aerial
        // makes up for TCL, Skyworth and the like open only in the maker's own player.
        Wallpapers.setSources(
            shownSources.filter { (it.kind == SourceKind.Hdmi || it.kind == SourceKind.DisplayPort) && '/' in it.id }
                .map { it.id to (it.deviceName?.let { d -> "${it.label} · $d" } ?: it.label) },
        )
        // Names typed on the phone page stand in for the apps' own, everywhere Home shows one.
        val named = all.map { e -> AppNames.of(e.key)?.let { e.copy(label = it) } ?: e }
        val arrangement = store.arrange(named + pinned) { folder, inside ->
            val shown = inside.take(9).map { it.art }
            val art = folderArt[folder.id]?.takeIf { (made, _) -> made.size == shown.size && made.indices.all { made[it] === shown[it] } }?.second
                ?: TileArtFactory.forFolder(shown).also { folderArt[folder.id] = shown to it }
            folderEntry(folder, art)
        }
        // With a PIN set the phone page can set the mode up too.
        val kids = Restricted.enabled || overlay == Overlay.Kids || AerialSettings.pinSet
        kidsCandidates = if (!kids) emptyList() else {
            val unpinned = shownSources.filter { it.id !in AerialSettings.pinnedSources }.map { sourceEntry(context, it) }
            arrangement.home.flatMap { e -> e.folder?.let { arrangement.folders[it.id].orEmpty() } ?: listOf(e) } +
                arrangement.hidden + unpinned
        }
        AppCatalog.kidsCandidates = kidsCandidates
        if (kids) noteKidsPackages()
        apps = when {
            Restricted.active -> Restricted.allowed.mapNotNull { key -> kidsCandidates.firstOrNull { it.key == key } }
            else -> AerialSettings.previewApps.takeIf { it > 0 }?.let { arrangement.home.take(it) } ?: arrangement.home
        }
        AppCatalog.home = arrangement.home
        AppCatalog.folderApps = arrangement.folders
        AppCatalog.hiddenApps = arrangement.hidden
        AppCatalog.folders = arrangement.home.filter { it.folder != null }
        folderApps = arrangement.folders
        hiddenApps = arrangement.hidden
    }

    /** Each input intent's player package, by the intent's URI: resolving it is a PackageManager query. */
    private val players = HashMap<String, String?>()

    private fun playerOf(source: TvSource): String? = players.getOrPut(source.intent.toUri(0)) {
        source.intent.component?.packageName
            ?: runCatching { context.packageManager.resolveActivity(source.intent, 0)?.activityInfo?.packageName }.getOrNull()
    }

    /** The packages Home Guard lets through in the mode, and the inputs' players it keeps away otherwise. */
    private fun noteKidsPackages() {
        val allowed = kidsCandidates.filter { it.key in Restricted.allowed }
            .mapNotNullTo(HashSet()) { e -> e.source?.let(::playerOf) ?: e.component.packageName }
        Restricted.notePackages(allowed, sources.mapNotNullTo(HashSet(), ::playerOf))
    }

    /**
     * Leaves the current mode after the correct PIN. The PIN
     * also unlocks the rest, as any PIN entry does: the parent who just typed it was asked again on
     * opening Settings right after (issue #718). Locked again as ever, on an app, the screensaver,
     * standby or Home.
     */
    fun leaveKidsMode() {
        overlay = Overlay.Pin(PinMode.Unlock) {
            Restricted.suspend()
            overlay = Overlay.None
        }
    }

    /** Enter a configured mode directly. Changing or leaving an active profile still needs its PIN. */
    fun toggleRestricted(kind: RestrictedKind) {
        if (!AerialSettings.pinSet || Restricted.allowedFor(kind).isEmpty()) {
            android.widget.Toast.makeText(context, R.string.halo_kids_configure_first, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val action = {
            if (Restricted.active && Restricted.kind == kind) Restricted.suspend()
            else Restricted.enter(kind)
            overlay = Overlay.None
            homeResetPending = true
            KidsWatch.poke()
        }
        if (Restricted.active) overlay = Overlay.Pin(PinMode.Verify) { action() } else action()
    }

    /** Opens the mode's setup: with the PIN, or choosing one first, since leaving the mode needs it. */
    fun setUpKidsMode() {
        if (!AerialSettings.pinSet) overlay = Overlay.Pin(PinMode.Create, fixedFrost = true) { overlay = Overlay.Kids }
        else whenUnlocked { overlay = Overlay.Kids }
    }

    /** An app or folder on Home, or an app inside a folder. */
    fun entry(key: String): AppEntry? = apps.firstOrNull { it.key == key } ?: folderApps.values.flatten().firstOrNull { it.key == key }

    /** The folders on Home, in order, for "Move to Folder". */
    fun folders() = store.folders()

    /**
     * Puts [key] into folder [id], or into a new folder named after what the app is, which takes
     * its place on Home. Returns the folder's key.
     */
    fun putInFolder(key: String, id: String?): String {
        val names = context.resources.getStringArray(R.array.folder_names)
        val app = entry(key)
        // Firmware apps are what most folders on a TV are for.
        val base = if (app != null && !app.removable && app.source == null) names[0] else context.getString(R.string.folder_default)
        val taken = store.folders().map { it.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in taken }
        val folder = store.putInFolder(key, id, name)
        arrange()
        return FOLDER_KEY_PREFIX + folder
    }

    fun takeOutOfFolder(key: String) {
        store.takeOutOfFolder(key)
        arrange()
    }

    fun renameFolder(id: String, name: String) {
        store.renameFolder(id, name)
        arrange()
    }

    fun ungroup(id: String) {
        store.ungroup(id)
        folderArt.remove(id)
        arrange()
    }

    /** Drops the picture chosen on the phone page; the tile goes back to the app's own artwork. */
    fun resetIcon(key: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { CustomIcons.clear(key) }
            CustomIcons.changed()
        }
    }

    /** A line at the top of Home that goes away by itself, confirming a choice made out of sight. */
    var notice by mutableStateOf<String?>(null); private set
    var noticeGlyph by mutableStateOf(Glyph.Power); private set
    private var noticeJob: Job? = null
    private var wallpaperShuffle: Job? = null
    private var manualCleanup: Job? = null

    fun runDesktopShortcut(action: DesktopShortcut, onOpen: (Intent) -> Unit) {
        if (overlay != Overlay.None || screensaverVisible || Restricted.active) return
        when (action) {
            DesktopShortcut.Source -> overlay = Overlay.ControlCenter(CcPage.Inputs, inputsFromDesktop = true)
            DesktopShortcut.Network -> openNetworkSettings(onOpen)
            DesktopShortcut.Clean -> cleanBackground()
            DesktopShortcut.Power -> overlay = Overlay.Power
            DesktopShortcut.Wallpaper -> shuffleWallpaper()
        }
    }

    fun openNetworkSettings(onOpen: (Intent) -> Unit) = whenUnlocked {
        val pages = SystemProbe.networkSettingsIntents(context, ethernet = network.kind == NetKind.Ethernet)
        LaunchFallback.arm(pages.drop(1))
        onOpen(pages.first())
    }

    fun cleanBackground() {
        if (Restricted.active || manualCleanup?.isActive == true) return
        manualCleanup = viewModelScope.launch {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            fun available() = ActivityManager.MemoryInfo().also(am::getMemoryInfo).availMem
            val (before, result) = withContext(Dispatchers.IO) { available() to BackgroundCleaner.clean(context) }
            val message = when (result.outcome) {
                BackgroundCleaner.Outcome.Unsupported -> context.getString(R.string.home_clean_unsupported)
                BackgroundCleaner.Outcome.Protected -> context.getString(R.string.home_clean_protected)
                BackgroundCleaner.Outcome.Failed -> context.getString(R.string.home_clean_failed)
                BackgroundCleaner.Outcome.Busy -> context.getString(R.string.home_clean_busy)
                BackgroundCleaner.Outcome.Done -> if (result.requested == 0) context.getString(R.string.home_clean_none) else {
                    delay(1200)
                    val changeMb = withContext(Dispatchers.IO) { (available() - before) / (1024 * 1024) }
                    val delta = if (changeMb >= 0) "+$changeMb" else "$changeMb"
                    context.getString(if (result.limitedVisibility) R.string.home_clean_limited else R.string.home_clean_result, result.requested, delta)
                }
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    fun shuffleWallpaper() {
        if (Restricted.active || wallpaperShuffle?.isActive == true) return
        val aerial = if (Wallpapers.selectedId == Wallpapers.LIVE)
            app.orchard.tv.ui.home.LiveFilm.onHome?.spot()?.first ?: Wallpapers.liveSpot()?.first else null
        val video = if (Wallpapers.isVideo()) app.orchard.tv.ui.home.HomeVideo.start()?.first else null
        overlay = Overlay.None
        wallpaperShuffle = viewModelScope.launch {
            try {
                val online = network.kind != NetKind.Offline
                if (online && Wallpapers.selectedId == Wallpapers.BING_ROTATION) notify(context.getString(R.string.cc_wallpaper_switching), Glyph.Photo)
                if (!Wallpapers.shuffleOnHome(aerial, video, online))
                    notify(context.getString(R.string.cc_wallpaper_unavailable), Glyph.Photo)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                DiagLog.e("Wallpaper shortcut failed", e)
                notify(context.getString(R.string.cc_wallpaper_unavailable), Glyph.Photo)
            }
        }
    }

    fun notify(text: String, glyph: Glyph = Glyph.Power) {
        notice = text
        noticeGlyph = glyph
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch {
            delay(4000)
            notice = null
        }
    }

    /** What the TV opens when switched on, named as Home names it; null for nothing. */
    fun bootTargetLabel(): String? {
        AerialSettings.bootApp?.let { pkg -> return entry(pkg)?.label ?: hiddenApps.firstOrNull { it.key == pkg }?.label ?: pkg }
        val id = AerialSettings.bootSource ?: return null
        return entry(SOURCE_KEY_PREFIX + id)?.label ?: sources.firstOrNull { it.id == id }?.label
    }

    /**
     * Opens [pkg] or the input [sourceId] when the TV is switched on, or nothing with both null,
     * and says so: the choice is made in a menu, and what it replaced is otherwise gone unseen.
     */
    fun chooseBootTarget(pkg: String? = null, sourceId: String? = null) {
        val before = bootTargetLabel()
        if (pkg != null) AerialSettings.chooseBootApp(pkg) else AerialSettings.chooseBootSource(sourceId)
        val after = bootTargetLabel()
        when {
            after == null -> before?.let { notify(context.getString(R.string.notice_boot_off, it)) }
            before != null && before != after -> notify(context.getString(R.string.notice_boot_switch, after, before))
            else -> notify(context.getString(R.string.notice_boot_on, after))
        }
    }

    /** Takes [source] out of the inputs list, and off Home, or puts it back (issues #279 #744). */
    fun setSourceHidden(source: TvSource, hidden: Boolean) {
        AerialSettings.setSourceHidden(source.id, hidden)
        arrange()
    }

    /** The phone page pins by input id. */
    private fun pinSourceById(id: String, pinned: Boolean) {
        sources.firstOrNull { it.id == id }?.let { setSourcePinned(it, pinned) }
    }

    /** Pins a TV input to Home (as the first tile, where it is easiest to reach) or takes it off. */
    fun setSourcePinned(source: TvSource, pinned: Boolean) {
        AerialSettings.setPinned(source.id, pinned)
        arrange()
        if (pinned) {
            val key = apps.firstOrNull { it.source?.id == source.id }?.key
            val first = apps.firstOrNull()?.key
            if (key != null && first != null && key != first) {
                store.move(key, first)
                arrange()
            }
        }
    }

    fun refreshSystem() {
        refreshSources(maxAgeMs = 30_000)
        if (systemJob?.isActive == true) return
        systemJob = viewModelScope.launch {
            val ctx = context
            // Brightness off the main thread too: on MiTV without picture_backlight its first read
            // probes the panel over binder (MitvPanel.usable).
            val (n, v) = withContext(Dispatchers.Default) {
                SystemProbe.network(ctx) to SystemProbe.volume(ctx)
            }
            // Home status before the brightness, apart from it: a brightness read that waits on a
            // vendor binder must not keep the panel saying "not the default home" (issue #892).
            homeStatus = withContext(Dispatchers.Default) { SystemProbe.homeStatus(ctx) }
            network = n; volume = v
            refreshBrightness()
        }
    }

    /** Re-probe when returning to Home or while the input picker is open. */
    fun refreshSources(maxAgeMs: Long = 0) {
        if (sourceJob?.isActive == true || sources.isNotEmpty() && SystemClock.elapsedRealtime() - sourcesReadAt < maxAgeMs) return
        sourceJob = viewModelScope.launch {
            val probe = ++sourceProbe
            val found = withContext(Dispatchers.Default) { SystemProbe.sources(context) }
            sourcesReadAt = SystemClock.elapsedRealtime()
            if (probe == sourceProbe || sources.isEmpty()) {
                if (updateSources(found)) arrange()
            }
        }
    }

    private fun updateSources(found: List<TvSource>): Boolean {
        // The USB player is found through PackageManager, independently of the TV input service.
        // During a provider restart it can be the only result even though the TV still has ports.
        val next = if (found.none { it.kind != SourceKind.Usb }) {
            sources.filter { it.kind != SourceKind.Usb } + found
        } else found
        // Intents have identity equality, even when they point to the same input.
        val same = next.size == sources.size && next.zip(sources).all { (new, old) ->
            new.copy(intent = old.intent) == old && new.intent.toUri(0) == old.intent.toUri(0)
        }
        if (same) return false
        sources = next
        return true
    }

    /** Refresh the guard and brightness while the control center is visible. */
    suspend fun refreshPanel() {
        homeStatus = withContext(Dispatchers.Default) { SystemProbe.homeStatus(context) }
        refreshBrightness()
    }

    suspend fun discoverBrightnessBoost() {
        XgimiBoost.discover(context)
        refreshBrightness()
    }

    /** Poll the light engine and Boost together, including changes from the native overlay. */
    private val brightnessRead = kotlinx.coroutines.sync.Mutex()

    suspend fun refreshBrightness() {
        if (!brightnessRead.tryLock()) return
        try {
            val (level, boost) = withContext(Dispatchers.Default) {
                Brightness.level(context) to XgimiBoost.enabled()
            }
            // Do not overwrite a step taken while this read was in flight.
            if (SystemClock.elapsedRealtime() - brightnessActedAt < POLL_QUIET_MS) return
            brightness = level
            brightnessBoost = boost
        } finally {
            brightnessRead.unlock()
        }
    }

    fun refreshNetwork() {
        // Connectivity sends available + capabilities in a burst. Read the latest state once,
        // off the input thread, rather than queueing Binder calls on every returned Home frame.
        networkJob?.cancel()
        networkJob = viewModelScope.launch {
            delay(100)
            network = withContext(Dispatchers.IO) { SystemProbe.network(context) }
        }
    }

    /**
     * For the volume broadcast, one per step. It used to run refreshSystem, which read the level,
     * then the inputs and brightness, and only then showed that level: holding a key on the slider,
     * the steps outran those reads, and it jumped back to older levels (issue #445).
     */
    fun refreshVolume() { volume = SystemProbe.volume(context) }

    fun adjustVolume(direction: Int) {
        SystemProbe.adjustVolume(context, direction)
        volume = SystemProbe.volume(context)
    }

    fun adjustBrightness(direction: Int) {
        val current = brightness
        if (xgimiBrightness && current != null) {
            // Step from what the row shows and hand the write to the queue: the key's own thread
            // stays free, and the row moves with the picture instead of after it.
            if (brightnessBoost == true && direction > 0) return
            // One step down from 10+ is ordinary 10; subsequent steps use DLP levels 9..1.
            val next = if (brightnessBoost == true) 1f else Brightness.xgimiStep(current, direction) ?: return
            if (brightnessBoost != null) brightnessBoost = false
            brightness = next
            brightnessActedAt = SystemClock.elapsedRealtime()
            brightnessSteps.trySend(Math.round(next * SystemProbe.xgimiBrightnessMax))
            return
        }
        brightness = Brightness.adjust(context, direction)
    }

    fun toggleMute() {
        SystemProbe.toggleMute(context)
        volume = SystemProbe.volume(context)
    }

    /** On a locked Home, says so (where it is unlocked) and returns true: the caller opens no menu. */
    fun noteHomeLocked(): Boolean {
        if (!AerialSettings.homeLocked) return false
        notify(context.getString(R.string.home_locked_notice), Glyph.Shield)
        return true
    }

    /** Runs [action] at once, or after the parental PIN in a restricted mode. */
    fun whenUnlocked(action: () -> Unit) {
        if (!Restricted.active || !AerialSettings.locked) action()
        else overlay = Overlay.Pin(PinMode.Unlock, fixedFrost = overlay is Overlay.Wallpaper || overlay is Overlay.WallpaperPicker,
            cancelTo = if (overlay is Overlay.Support) Overlay.Support() else Overlay.None) {
            overlay = Overlay.None
            action()
        }
    }

    fun hide(key: String) {
        store.hide(key)
        arrange()
    }

    fun unhide(key: String) {
        store.unhide(key)
        arrange()
    }

    /** Starts moving [key] on Home, or inside the open folder [folder] (issue #1344). */
    fun startMove(key: String, folder: String? = null) {
        overlay = folder?.let { Overlay.Folder(it) } ?: Overlay.None
        movingKey = key
        movingInFolder = folder
    }

    /** Moves the app being moved by [delta] slots in the visible grid, or in its folder's. */
    fun moveBy(delta: Int) {
        val key = movingKey ?: return
        val folder = movingInFolder
        val list = if (folder != null) folderApps[folder].orEmpty() else apps
        val from = list.indexOfFirst { it.key == key }
        if (from < 0) return
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (to == from) return
        if (folder != null) store.moveInFolder(key, list[to].key) else store.move(key, list[to].key)
        arrange()
    }

    fun endMove() { movingKey = null; movingInFolder = null }

    /**
     * Home was pressed. On Home itself focus goes back to the top row, as on tvOS; coming back
     * from an app opened from the grid, focus stays on that app's tile.
     */
    fun onHomePressed(resetFocus: Boolean = true) {
        screensaverVisible = false
        AerialSettings.relock()
        overlay = Overlay.None
        movingKey = null
        movingInFolder = null
        if (resetFocus) homeResetPending = true
    }

    override fun onCleared() {
        CustomIcons.removeOnChange(customIconsChanged)
        if (AppCatalog.renameFolder == ::renameFolder) AppCatalog.renameFolder = null
        if (AppCatalog.pinSource == ::pinSourceById) AppCatalog.pinSource = null
        if (AppCatalog.layout === layoutOps) AppCatalog.layout = null
    }
}

