package app.orchard.tv.settings

import app.orchard.tv.system.Sounds

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import android.os.SystemClock
import android.provider.Settings
import app.orchard.tv.apps.IconLibrary
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.system.DeviceClass
import app.orchard.tv.wallpaper.AerialFormats
import app.orchard.tv.wallpaper.AerialQuality
import java.security.MessageDigest

/**
 * How the focused app shows itself, named after tvOS's Accessibility > Increase Contrast > Focus Style.
 *
 * tvOS's standard focus relies on the Siri Remote's touch surface: the icon tilts with the thumb, and
 * that motion is what the eye follows. With the D-pad remotes these TVs ship with, the icon only
 * grows, and owners lost track of it. The personal style uses the Clean Your TV translucent focus plate.
 */
enum class FocusStyle(val key: String) {
    Standard("standard"), HighContrast("high_contrast"), LiquidSlide("liquid_slide"), ClassicGlassSlide("classic_glass_slide");

    val sliding: Boolean get() = this == LiquidSlide || this == ClassicGlassSlide

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: HighContrast
    }
}

/**
 * Where interface sounds come from. The TV's own are silent wherever its key sound setting is off,
 * which many TVs ship with (Sony, issue #160; #169), so that is not the default there.
 */
enum class UiSounds(val key: String) {
    Tv("tv"), Aerial("aerial"), Soft("soft"), Crystal("crystal"), Off("off");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key }
    }
}

/**
 * How much of the interface's light and motion to draw. Full is the glass panels, a focused tile's
 * sheen, parallax and shadow. Lite draws the panels in plain dark glass (no offscreen layer per
 * frame), and a focused tile without sheen, parallax or shadow (issues #232, #354). A separate
 * setting controls the refresh rate. Auto is Lite on a low-end TV (DeviceClass) and Full elsewhere.
 */
enum class Effects(val key: String) {
    Auto("auto"), Full("full"), Lite("lite");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: Auto
    }
}

/**
 * 24- or 12-hour time. System follows the TV's own setting, and 24 hours where the TV has none: an
 * unset setting means the locale's habit, and zh_CN's is 12-hour, which TV clocks here never show
 * (TCL 65S515D, issue #15).
 */
enum class ClockHours(val key: String) {
    System("system"), H24("24"), H12("12");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: System
    }
}

/** Aerial's own preferences. Compose state, written on the main thread only. */
object AerialSettings {
    private const val PREFS = "settings"
    private var started = false
    private lateinit var app: Context

    private var chosenFocusStyle by mutableStateOf(FocusStyle.ClassicGlassSlide)

    /** The style chosen; always the white frame in Elders mode (Restricted), where it is easiest to see (#969). */
    val focusStyle: FocusStyle get() = if (Restricted.active && Restricted.kind == RestrictedKind.Elders) FocusStyle.HighContrast else chosenFocusStyle


    /**
     * TV inputs the owner took out of the inputs list, by id: ports the firmware lists but the TV
     * does not have (TCL 75V2 lists four HDMI for its two, issue #279), or never uses (#744).
     */
    var hiddenSources by mutableStateOf<Set<String>>(emptySet()); private set

    /**
     * Switch to an input when the device on it switches itself on over HDMI-CEC (CecSwitch, issue
     * #1020). Off unless chosen: a console waking should not take the TV from everyone.
     */
    var cecSwitch by mutableStateOf(false); private set

    /** TV inputs pinned to Home as tiles, by TvInputInfo id. */
    var pinnedSources by mutableStateOf<Set<String>>(emptySet()); private set

    /**
     * The input to open when the TV is switched on (a set-top box, an Apple TV), by TvSource id;
     * null for none. Home still comes back to Aerial. Issue #25.
     */
    var bootSource by mutableStateOf<String?>(null); private set

    /**
     * An app to open when the TV is switched on instead of an input, by package name: a live TV
     * app that plays the last channel. Only one of this and [bootSource] is set.
     */
    var bootApp by mutableStateOf<String?>(null); private set

    /**
     * Only the top row on Home, low on the screen, so the wallpaper (a family photo) shows above it,
     * as tvOS does under a full-screen top shelf. The rest of the grid is one press down.
     */
    var oneRowHome by mutableStateOf(true); private set

    /**
     * Apps a row on Home: [HOME_COLUMNS], five by default as Aerial always had, six as tvOS 26 lays
     * them out, four for bigger tiles from the sofa. Folders follow it.
     */
    private var chosenColumns by mutableIntStateOf(DEFAULT_HOME_COLUMNS)

    /** The number chosen; [Restricted.COLUMNS] in Kids and Elders mode, for bigger tiles from the sofa. */
    val homeColumns: Int get() = if (Restricted.active) Restricted.COLUMNS else chosenColumns

    /**
     * Home shows only its first this many tiles, for trying a nearly empty Home on a TV that has
     * many apps (ConfigReceiver preview_apps). Kept in memory only: nothing is hidden or moved,
     * and the next start, or 0, shows them all again.
     */
    var previewApps by mutableIntStateOf(0)

    /** In one-row mode, the top of the second row peeking under the first; off hides it until you go down. */
    var peekNextRow by mutableStateOf(false); private set

    /** Interface sounds (system/Sounds), as tvOS plays them on every press. */
    var uiSounds by mutableStateOf(UiSounds.Aerial); private set

    const val DAY_MINUTES = 1440
    /** The choices for [photoMinutes]: a day, an hour, 15, 5 and 1 minutes. */
    val PHOTO_MINUTES = listOf(DAY_MINUTES, 60, 15, 5, 1)

    /**
     * Home's apps stay where they are: holding OK or Menu on one opens no menu, so nothing gets
     * moved, hidden, put in a folder or uninstalled by a stray press (issues #717 #1013 #1106).
     * Unlocking asks for the parental PIN when one is set.
     */
    var homeLocked by mutableStateOf(false); private set

    /** The Liquid Glass plate under the top row; some prefer the apps straight on the wallpaper (#151). */
    var homePlate by mutableStateOf(true); private set
    var compactDockCorners by mutableStateOf(false); private set
    var dockSize by mutableStateOf(DockSize.DEFAULT); private set
    var plateStyle by mutableStateOf(1); private set

    /** Individual visibility controls for the desktop clock. */
    var showHomeGreeting by mutableStateOf(true); private set
    var showHomeTime by mutableStateOf(true); private set
    var showHomeDate by mutableStateOf(true); private set

    fun chooseShowHomeGreeting(value: Boolean) {
        showHomeGreeting = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("show_home_greeting", value) }
    }

    fun chooseShowHomeTime(value: Boolean) {
        showHomeTime = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("show_home_time", value) }
    }

    fun chooseShowHomeDate(value: Boolean) {
        showHomeDate = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("show_home_date", value) }
    }

    var clock24Hour by mutableStateOf(true); private set
    var flipClock24Hour by mutableStateOf(true); private set
    fun chooseFlipClock24Hour(value: Boolean) {
        flipClock24Hour = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("flip_clock_24_hour", value) }
    }
    var flipClockSeconds by mutableStateOf(false); private set
    /** Numeric seconds (0), or a blinking colon between hours and minutes (1). */
    var flipClockSecondsStyle by mutableIntStateOf(0); private set
    fun chooseFlipClockSecondsStyle(value: Int) {
        if (value !in 0..1) return
        flipClockSecondsStyle = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("flip_clock_seconds_style", value) }
    }
    fun chooseClock24Hour(value: Boolean) {
        chooseClockHours(if (value) ClockHours.H24 else ClockHours.H12)
    }
    fun chooseFlipClockSeconds(value: Boolean) {
        flipClockSeconds = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("flip_clock_seconds", value) }
    }
    var clockRight by mutableStateOf(false); private set
    var clockPosition by mutableStateOf(0); private set
    var clockSizeMode by mutableStateOf(1); private set
    var clockTextColor by mutableStateOf(0); private set

    /** 0: beside the greeting, 1: Home's usual right position, 2: upper-right corner. */
    var settingsIconPosition by mutableStateOf(1); private set
    var settingsIconVisibility by mutableIntStateOf(0); private set
    var desktopShortcuts by mutableStateOf(emptyList<DesktopShortcut>()); private set

    /** The date and weather over a big clock above the top row, instead of one small line in the corner. */
    var largeClock by mutableStateOf(true); private set

    /**
     * How often "My Photos, in turn" moves to the next photo, in minutes; a day (1440) unless the
     * owner chose shorter, for a home that wants Home to be a slideshow (issue #1314).
     */
    var photoMinutes by mutableIntStateOf(DAY_MINUTES); private set

    /** 24- or 12-hour time, or as the TV is set (issues #1324 #1044). */
    var clockHours by mutableStateOf(ClockHours.System); private set

    /**
     * The moving wallpaper (aerial films, the owner's own videos) plays on the top row whatever the
     * keys do, under a little shade, rather than only once Home has sat still (issues #360, #456).
     * The grid below and panels still stop it: they cover it.
     */
    var wallpaperAlwaysMoves by mutableStateOf(true); private set

    /** The weather beside the clock; off for those who want the time alone (issue #472). */
    var showWeather by mutableStateOf(true); private set

    /** Show the Chinese lunar date in the Home clock. */
    var showLunarDate by mutableStateOf(false); private set

    /** Show the TV's available memory and internal storage below the Home clock. */
    var showDeviceCapacity by mutableStateOf(true); private set

    /**
     * The time over Aerial's aerial and photo screensavers (issue #240: TCL's firmware puts its own
     * clock over the system screensaver). The clock screensaver is the clock and keeps it.
     */
    var screensaverClock by mutableStateOf(true); private set

    /** Every app's name under its tile, not only the focused one's (issue #28), the top row's on the glass plate too. */
    private var chosenNameStyle by mutableStateOf(0)

    /** As chosen; always every name in Elders mode (Restricted). */
    val appNameStyle: Int get() = if ((Restricted.active && Restricted.kind == RestrictedKind.Elders)) 1 else chosenNameStyle
    val showAllNames: Boolean get() = appNameStyle == 1
    val largeAppTitle: Boolean get() = appNameStyle == 2

    /** Back on Home's top row starts the screensaver, as on tvOS; off for homes where it gets pressed by accident (issue #94). */
    var backStartsScreensaver by mutableStateOf(true); private set

    /**
     * Parental PIN (issue #10): asked before TV settings open and before hidden apps come back.
     * Kept as a SHA-256 hash. One right entry holds for a while, until Home is pressed, Aerial
     * leaves the screen or the screensaver starts.
     */
    var pinSet by mutableStateOf(false); private set

    /**
     * The PIN is four presses of the arrow keys rather than four digits: quicker on a remote with
     * no number keys, and a child watching sees nothing on screen to copy (issue #368).
     */
    var pinArrows by mutableStateOf(false); private set
    private var pinHash: String? = null
    private var unlockedUntil = 0L
    private const val UNLOCK_MS = 10 * 60 * 1000L

    /**
     * Minutes of no input on Home before Aerial's screensaver starts (issue #66). The firmware's own
     * screensaver still caps it: Aerial starts just ahead of that one, see MainActivity.
     * [NEVER] starts none, and switches off the system's while that is Aerial's (issue #333).
     */
    var autoCleanIdle by mutableStateOf(false); private set
    var screensaverMinutes by mutableStateOf(DEFAULT_SCREENSAVER_MINUTES); private set


    const val NEVER = 0

    val screensaverChoices = listOf(2, 5, 10, 20, NEVER)

    /** Which of Apple's files the aerial screensaver plays; Auto is the best this TV decodes (issues #198, #217). */
    var aerialQuality by mutableStateOf(AerialQuality.Auto); private set

    var videoWallpaperMuted by mutableStateOf(true); private set
    var videoWallpaperFit by mutableStateOf(false); private set

    var effects by mutableStateOf(Effects.Auto); private set

    /** Refresh rate requested by the Aerial window; Auto only switches to OS-declared seamless modes. */

    /** This TV counts as low-end for [Effects.Auto]; see DeviceClass. */
    var lowEnd = false; private set

    /** Draw the lighter interface (see [Effects]). */
    val lite: Boolean get() = effects == Effects.Lite || (effects == Effects.Auto && lowEnd)
    private const val DEFAULT_SCREENSAVER_MINUTES = 5

    val HOME_COLUMNS = 4..6
    private const val DEFAULT_HOME_COLUMNS = 5

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        chosenFocusStyle = FocusStyle.of(prefs.getString("focus_style", FocusStyle.ClassicGlassSlide.key))
        pinnedSources = prefs.getStringSet("pinned_sources", null)?.toSet() ?: emptySet()
        hiddenSources = prefs.getStringSet("hidden_sources", null)?.toSet() ?: emptySet()
        cecSwitch = prefs.getBoolean("cec_switch", false)
        bootSource = prefs.getString("boot_source", null)
        bootApp = prefs.getString("boot_app", null)
        pinHash = prefs.getString("pin_hash", null)
        pinSet = pinHash != null
        pinArrows = prefs.getBoolean("pin_arrows", false)
        oneRowHome = prefs.getBoolean("one_row_home", true)
        peekNextRow = prefs.getBoolean("peek_next_row", false)
        chosenColumns = prefs.getInt("home_columns", DEFAULT_HOME_COLUMNS).takeIf { it in HOME_COLUMNS } ?: DEFAULT_HOME_COLUMNS
        showHomeGreeting = prefs.getBoolean("show_home_greeting", true)
        showHomeTime = prefs.getBoolean("show_home_time", true)
        showHomeDate = prefs.getBoolean("show_home_date", true)
        clock24Hour = prefs.getBoolean("clock_24_hour", true)
        flipClock24Hour = prefs.getBoolean("flip_clock_24_hour", clock24Hour)
        if (!prefs.contains("flip_clock_24_hour")) prefs.edit { putBoolean("flip_clock_24_hour", flipClock24Hour) }
        flipClockSeconds = prefs.getBoolean("flip_clock_seconds", false)
        flipClockSecondsStyle = prefs.getInt("flip_clock_seconds_style", 0).coerceIn(0, 1)
        clockRight = prefs.getBoolean("clock_right", false)
        largeClock = prefs.getBoolean("large_clock", true)
        clockPosition = prefs.getInt("clock_position", if (clockRight) 1 else 0).coerceIn(0, 3)
        clockSizeMode = if (prefs.contains("clock_size_mode_v2")) prefs.getInt("clock_size_mode_v2", 0).coerceIn(0, 2) else (prefs.getInt("clock_size_mode", if (largeClock) 1 else 0) - 1).coerceIn(0, 1)
        largeClock = true
        clockTextColor = prefs.getInt("clock_text_color", 0).coerceIn(0, 2)
        settingsIconPosition = prefs.getInt("settings_icon_position", 1).coerceIn(0, 2)
        settingsIconVisibility = prefs.getInt("settings_icon_visibility", if (prefs.getBoolean("settings_icon_auto_fade", true)) 1 else 0).coerceIn(0, 2)
        desktopShortcuts = DesktopShortcut.decode(prefs.getString(DesktopShortcut.PREF_KEY, null))
        clockHours = if (prefs.contains("clock_hours")) ClockHours.of(prefs.getString("clock_hours", null))
            else if (clock24Hour) ClockHours.H24 else ClockHours.H12
        homeLocked = prefs.getBoolean("home_locked", false)
        photoMinutes = prefs.getInt("photo_minutes", DAY_MINUTES).takeIf { it in PHOTO_MINUTES } ?: DAY_MINUTES
        homePlate = prefs.getBoolean("home_plate", true)
        compactDockCorners = prefs.getBoolean("compact_dock_corners", false)
        dockSize = DockSize.normalize(prefs.getInt("dock_size", DockSize.DEFAULT))
        plateStyle = prefs.getInt("plate_style", if (prefs.contains("home_plate")) { if (homePlate) 0 else 2 } else 1).coerceIn(0, 2)
        homePlate = plateStyle != 2
        chosenNameStyle = prefs.getInt("app_name_style", if (prefs.getBoolean("show_all_names", false)) 1 else 0).takeIf { it in 0..2 } ?: 0
        wallpaperAlwaysMoves = prefs.getBoolean("wallpaper_always_moves", true)
        showWeather = prefs.getBoolean("show_weather", true)
        showLunarDate = prefs.getBoolean("show_lunar_date", true)
        showDeviceCapacity = prefs.getBoolean("show_device_capacity", true)
        screensaverClock = prefs.getBoolean("screensaver_clock", true)
        // Before 1.28 this was on or off; on meant whichever sounds Aerial played.
        uiSounds = UiSounds.of(prefs.getString("ui_sounds_kind", null))
            ?: if (prefs.contains("ui_sounds") && !prefs.getBoolean("ui_sounds", true)) UiSounds.Off else UiSounds.Soft
        backStartsScreensaver = prefs.getBoolean("back_starts_screensaver", true)
        autoCleanIdle = prefs.getBoolean("auto_clean_idle", true)
        screensaverMinutes = prefs.getInt("screensaver_minutes", DEFAULT_SCREENSAVER_MINUTES)
        aerialQuality = AerialQuality.of(prefs.getString("aerial_quality", null))
        videoWallpaperMuted = prefs.getBoolean("video_wallpaper_muted", true)
        videoWallpaperFit = prefs.getBoolean("video_wallpaper_fit", false)
        effects = Effects.of(prefs.getString("effects", null))
        lowEnd = DeviceClass.lowEnd(app)
    }

    fun chooseBootSource(id: String?) {
        bootSource = id
        bootApp = null
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("boot_source", id).remove("boot_app") }
    }

    fun chooseBootApp(pkg: String?) {
        bootApp = pkg
        bootSource = null
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("boot_app", pkg).remove("boot_source") }
    }

    /** Something opens when the TV is switched on. */
    val hasBootTarget: Boolean get() = bootSource != null || bootApp != null

    val locked: Boolean get() = pinSet && SystemClock.elapsedRealtime() > unlockedUntil

    fun unlock(pin: String): Boolean {
        if (hash(pin) != pinHash) return false
        unlockedUntil = SystemClock.elapsedRealtime() + UNLOCK_MS
        return true
    }

    fun relock() { unlockedUntil = 0L }

    /** Whether [pin] is the PIN, without unlocking anything: for leaving Kids mode and its time limits. */
    fun pinMatches(pin: String): Boolean = pinHash != null && hash(pin) == pinHash

    /** Sets the PIN, digits or [arrows] (U, D, L, R), or turns it off with null. */
    fun choosePin(pin: String?, arrows: Boolean = false) {
        pinHash = pin?.let(::hash)
        pinSet = pinHash != null
        pinArrows = pin != null && arrows
        // Locked from the start: a parent who sets the PIN and hands the remote over expects it
        // to hold at once, not after the next Home press (issue #718).
        unlockedUntil = 0L
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("pin_hash", pinHash); putBoolean("pin_arrows", pinArrows) }
    }

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest("aerial:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

    fun chooseOneRowHome(on: Boolean) {
        oneRowHome = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("one_row_home", on) }
    }

    fun chooseHomeColumns(columns: Int) {
        if (columns !in HOME_COLUMNS) return
        chosenColumns = columns
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("home_columns", columns) }
    }

    fun choosePeekNextRow(on: Boolean) {
        peekNextRow = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("peek_next_row", on) }
    }

    fun chooseUiSounds(kind: UiSounds) {
        uiSounds = kind
        Sounds.prepare()
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("ui_sounds_kind", kind.key) }
    }

    fun chooseCompactDockCorners(compact: Boolean) {
        compactDockCorners = compact
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("compact_dock_corners", compact) }
    }

    fun chooseDockSize(value: Int) {
        if (!DockSize.valid(value)) return
        dockSize = value
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("dock_size", value) }
    }

    fun choosePlateStyle(style: Int) {
        plateStyle = style.coerceIn(0, 2)
        chooseHomePlate(plateStyle != 2)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("plate_style", plateStyle) }
    }

    fun chooseHomePlate(on: Boolean) {
        homePlate = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("home_plate", on) }
    }

    fun chooseSettingsIconPosition(value: Int) {
        settingsIconPosition = value.coerceIn(0, 2)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("settings_icon_position", settingsIconPosition) }
    }

    fun chooseSettingsIconVisibility(value: Int) {
        settingsIconVisibility = value.coerceIn(0, 2)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("settings_icon_visibility", settingsIconVisibility) }
    }

    fun chooseDesktopShortcuts(shortcuts: List<DesktopShortcut>) {
        val next = shortcuts.distinct()
        if (next.size > DesktopShortcut.LIMIT || next == desktopShortcuts) return
        desktopShortcuts = next
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            if (next.isEmpty()) remove(DesktopShortcut.PREF_KEY)
            else putString(DesktopShortcut.PREF_KEY, next.joinToString(",") { it.key })
        }
    }

    fun toggleDesktopShortcut(shortcut: DesktopShortcut) {
        val current = desktopShortcuts
        chooseDesktopShortcuts(if (shortcut in current) current - shortcut else current + shortcut)
    }

    fun chooseClockTextColor(value: Int) {
        clockTextColor = value.coerceIn(0, 2)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("clock_text_color", clockTextColor) }
    }

    fun chooseClockPosition(value: Int) {
        clockPosition = value.coerceIn(0, 3)
        chooseClockRight(clockPosition == 1)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("clock_position", clockPosition) }
    }

    fun chooseClockSizeMode(value: Int) {
        clockSizeMode = value.coerceIn(0, 2)
        chooseLargeClock(true)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("clock_size_mode_v2", clockSizeMode) }
    }

    fun chooseClockRight(on: Boolean) {
        clockRight = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("clock_right", on) }
    }

    fun chooseLargeClock(on: Boolean) {
        largeClock = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("large_clock", on) }
    }

    fun choosePhotoMinutes(minutes: Int) {
        if (minutes !in PHOTO_MINUTES) return
        photoMinutes = minutes
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("photo_minutes", minutes) }
    }

    fun chooseHomeLocked(on: Boolean) {
        homeLocked = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("home_locked", on) }
    }

    fun chooseClockHours(hours: ClockHours) {
        clockHours = hours
        if (hours != ClockHours.System) clock24Hour = hours == ClockHours.H24
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("clock_hours", hours.key)
            putBoolean("clock_24_hour", clock24Hour)
        }
    }

    fun chooseShowAllNames(on: Boolean) = chooseAppNameStyle(if (on) 1 else 0)

    fun chooseAppNameStyle(style: Int) {
        if (style !in 0..2) return
        chosenNameStyle = style
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putInt("app_name_style", style); putBoolean("show_all_names", style == 1)
        }
    }

    fun chooseVideoWallpaperMuted(on: Boolean) {
        videoWallpaperMuted = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("video_wallpaper_muted", on) }
    }

    fun chooseVideoWallpaperFit(on: Boolean) {
        videoWallpaperFit = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("video_wallpaper_fit", on) }
    }

    fun chooseWallpaperAlwaysMoves(on: Boolean) {
        wallpaperAlwaysMoves = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("wallpaper_always_moves", on) }
    }

    fun chooseShowWeather(on: Boolean) {
        showWeather = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("show_weather", on) }
    }

    fun chooseShowLunarDate(on: Boolean) {
        showLunarDate = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("show_lunar_date", on) }
    }

    fun chooseShowDeviceCapacity(on: Boolean) {
        showDeviceCapacity = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("show_device_capacity", on) }
    }

    fun chooseScreensaverClock(on: Boolean) {
        screensaverClock = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("screensaver_clock", on) }
    }

    fun chooseBackStartsScreensaver(on: Boolean) {
        backStartsScreensaver = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("back_starts_screensaver", on) }
    }

    fun chooseAerialQuality(quality: AerialQuality) {
        AerialFormats.resetLegacyTrial()
        aerialQuality = quality
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("aerial_quality", quality.key) }
    }

    fun chooseScreensaverMinutes(minutes: Int) {
        screensaverMinutes = minutes
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt("screensaver_minutes", minutes) }
        GuardSetup.setSystemScreensaverOff(app, minutes == NEVER)
    }

    fun chooseCecSwitch(on: Boolean) {
        cecSwitch = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("cec_switch", on) }
    }

    fun setSourceHidden(inputId: String, hidden: Boolean) {
        hiddenSources = if (hidden) hiddenSources + inputId else hiddenSources - inputId
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putStringSet("hidden_sources", hiddenSources) }
    }

    fun setPinned(inputId: String, pinned: Boolean) {
        pinnedSources = if (pinned) pinnedSources + inputId else pinnedSources - inputId
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putStringSet("pinned_sources", pinnedSources) }
    }


    fun chooseAutoCleanIdle(on: Boolean) {
        autoCleanIdle = on
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("auto_clean_idle", on) }
    }

    fun chooseEffects(choice: Effects) {
        effects = choice
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("effects", choice.key) }
    }

    fun chooseFocusStyle(style: FocusStyle) {
        chosenFocusStyle = style
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("focus_style", style.key) }
    }

}
