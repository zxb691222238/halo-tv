package app.orchard.tv.lite

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.orchard.tv.lite.Ui.textPx
import java.net.NetworkInterface

/**
 * The full app's Liquid Glass for panels: the frosted wallpaper behind the panel, at half its light
 * so white text reads on snow (LiquidGlass's PanelTint), cut to the panel's outline with its lit
 * edge. Baked once the panel knows where it sits, so a panel is one image draw.
 */
class GlassBox(context: Context, private val radius: Float, private val bottomCorners: Boolean = true) : FrameLayout(context) {
    private var baked: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    /**
     * The stand-in's own paint: drawn with [paint], its 90% stayed in the paint's alpha and every
     * baked glass after it let Home show through (Personalize over the tiles, MiTV-MFTR0).
     */
    private val fill = Shapes.Tint()

    init { setWillNotDraw(false) }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed || baked == null) post { bake() }
    }

    /**
     * Baked from where layout puts the panel, not where it is drawn this frame: a sheet sliding in
     * or a menu growing out of its tile is moved and scaled by View properties, and baked in
     * passing it took its glass from the wrong part of the wallpaper (off the screen: clear).
     */
    private fun bake() {
        val frost = Glass.frost ?: return invalidate()
        var x = 0f; var y = 0f
        var v: View? = this
        while (v != null) { x += v.left - v.scrollX; y += v.top - v.scrollY; v = v.parent as? View }
        val at = RectF(x, y, x + width, y + height)
        baked = Shapes.glass(frost, Ui.screenW, Ui.screenH, at, Ui.px(radius), Ui.px(1.2f), Glass.PANEL_TINT, bottomCorners)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val b = baked
        if (b != null) canvas.drawBitmap(b, 0f, 0f, paint)
        else if (width > 0 && height > 0) {
            val r = Ui.px(radius)
            fill.draw(canvas, Shapes.mask(width, height, r, if (bottomCorners) r else 0f), 0f, 0f, Ui.GLASS)
        }
    }
}

object Glass {
    /** The frosted wallpaper panels are made from; null in no wallpaper's light. */
    @Volatile var frost: Bitmap? = null

    val PANEL_TINT = ColorMatrixColorFilter(floatArrayOf(
        0.48f, 0f, 0f, 0f, 14f,
        0f, 0.48f, 0f, 0f, 14f,
        0f, 0f, 0.48f, 0f, 14f,
        0f, 0f, 0f, 1f, 0f,
    ))
}

/** A line of text in one of the full app's Type styles. */
fun Context.label(text: String, size: Float, weight: Int, color: Int = Ui.WHITE, display: Boolean = false, spacingEm: Float = 0f): TextView =
    TextView(this).apply {
        this.text = text
        setTextColor(color)
        textPx(size)
        typeface = Ui.font(weight, if (display) 32f else 14f)
        includeFontPadding = false
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        if (spacingEm != 0f && Build.VERSION.SDK_INT >= 21) letterSpacing = spacingEm
    }

private fun space(context: Context, h: Float) = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.pxi(h)) }

private fun LinearLayout.add(v: View, w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Float = 0f): View {
    addView(v, LinearLayout.LayoutParams(w, h).apply { topMargin = Ui.pxi(top) })
    return v
}

/** Control Center pages, including Lite-only verified online and phone updates. */
enum class CcPage { Main, Boot, Inputs, Color, Update, Power, Setup }

/**
 * Control Center, as the full app's ControlCenter main page: the time and date with the network,
 * three round buttons (inputs, network, settings), volume and brightness, Personalize, what the TV
 * starts on, and whether Aerial is the TV's Home. Home stays sharp behind it under a dark veil.
 * The network and settings sit behind the parental PIN ([locked]).
 */
class ControlCenter(
    context: Context,
    close: () -> Unit,
    page: CcPage,
    private val open: (Intent) -> Unit,
    private val locked: (() -> Unit) -> Unit,
    private val personalize: () -> Unit,
    private val wallpaper: () -> Unit,
    private val screensaver: () -> Unit,
    private val showSupport: () -> Unit,
    private val showNotice: () -> Unit,
    private val colorChanged: () -> Unit,
    private val goTo: (CcPage) -> Unit,
    private val bootLabel: String?,
    private val clearBoot: () -> Unit,
    private val noInputs: () -> Unit,
    /** Kids and Elders mode: leaving it (behind the PIN), and back into it. */
    private val kidsLeave: () -> Unit = {},
    private val kidsToggle: (KidsKind) -> Unit = {},
    private val shortcut: (DesktopShortcut) -> Unit,
) : Sheet(context, close) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.pxi(16f), Ui.pxi(16f), Ui.pxi(16f), Ui.pxi(16f)) }

    private var kidsTimeLabel: TextView? = null
    private var kidsDateLabel: TextView? = null

    fun refreshTime() {
        kidsTimeLabel?.text = timeText(context)
        kidsDateLabel?.text = dateText()
    }

    private var setupStatus: TextView? = null
    private var guardStatus: TextView? = null
    private val guardListener: () -> Unit = ::refreshSetupStatus
    private var updateEntry: MenuRow? = null
    private var onlineButton: MenuRow? = null
    private var pendingButton: MenuRow? = null
    private var updateStatus: TextView? = null
    private var releaseNotes: TextView? = null
    private val updateListener: () -> Unit = { refreshUpdateUi() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (setupStatus != null) {
            LiteHomeGuard.observe(guardListener)
            refreshSetupStatus()
        }
        LiteOnlineUpdates.observe(updateListener)
        LiteOnlineUpdates.refreshUploaded(context)
        refreshUpdateUi()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) refreshSetupStatus()
    }

    private fun refreshSetupStatus() {
        val status = setupStatus ?: return
        status.setText(if (isHome(context)) R.string.cc_home_default else R.string.cc_home_not_default)
        guardStatus?.setText(when {
            !LiteHomeGuard.supported() -> R.string.lite_guard_unsupported
            !LiteHomeGuard.authorized(context) -> R.string.lite_guard_off
            LiteHomeGuard.connected() -> R.string.lite_guard_connected
            else -> R.string.lite_guard_waiting
        })
    }

    override fun onDetachedFromWindow() {
        LiteHomeGuard.removeObserver(guardListener)
        LiteOnlineUpdates.removeObserver(updateListener)
        super.onDetachedFromWindow()
    }

    init {
        // The veil over Home: the full app's 45% black.
        addView(View(context).apply { setBackgroundColor(0x73000000) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val panel = GlassBox(context, 24f)
        val panelHeight = (Ui.screenH - Ui.pxi(48f)).coerceAtLeast(Ui.pxi(200f))
        addView(panel, LayoutParams(Ui.pxi(410f), panelHeight, Gravity.TOP or Gravity.END).apply {
            topMargin = Ui.pxi(24f); rightMargin = Ui.pxi(32f)
        })
        val contentViewport = Viewport(context)
        panel.addView(contentViewport, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentViewport.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroller = col
        viewport = panelHeight
        when (page) {
            CcPage.Main -> if (Kids.active) kidsMain() else main()
            CcPage.Boot -> boot()
            CcPage.Inputs -> inputs()
            CcPage.Color -> color()
            CcPage.Update -> update()
            CcPage.Power -> power()
            CcPage.Setup -> setupHome()
        }
        // In Kids mode on leaving it, as the full app.
        focusFirst(when {
            page == CcPage.Inputs -> 1
            page == CcPage.Main && Kids.active && OutputDevice.showsVolume(context) -> 1
            else -> 0
        })
    }

    private fun volumeRow(): SliderRow = SliderRow(
        context,
        glyph = { if (it <= 0f) Glyph.SpeakerMuted else Glyph.Speaker },
        read = { audio.getStreamVolume(AudioManager.STREAM_MUSIC) to audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) },
        write = { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, AudioManager.FLAG_PLAY_SOUND) },
        shown = { v, _ -> if (v == 0) context.getString(R.string.cc_muted) else v.toString() },
    )

    /** Kids and Elders mode's page, as the full app's KidsPage: the time, volume, the day's time left, leaving. */
    private fun kidsMain() {
        col.add(context.label(timeText(context), 27.3f, 600, spacingEm = 0.05f).also { kidsTimeLabel = it })
        col.add(context.label(dateText(), 13f, 500, Ui.SECONDARY).also { kidsDateLabel = it }, top = 4f)
        kidsTimeLine(context)?.let { col.add(context.label(it, 13f, 500, Ui.SECONDARY), top = 6f) }
        // A box or stick with its volume fixed has no sound level of its own (OutputDevice, #1307).
        val volume = if (OutputDevice.showsVolume(context)) volumeRow() else null
        if (volume != null) col.add(volume, top = 12f)
        val leave = MenuRow(context, Glyph.Shield, context.getString(if (Kids.kind == KidsKind.Kids) R.string.cc_kids_leave else R.string.cc_elders_leave))
            .apply { action = kidsLeave }
        col.add(leave, top = if (volume != null) 6f else 12f)
        if (volume != null) row(volume)
        row(leave)
    }

    private fun main() {
        fun actionsRow(vararg controls: Control) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            controls.forEachIndexed { index, control ->
                line.addView(control, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) leftMargin = Ui.pxi(8f)
                })
            }
            col.add(line, top = 6f)
            row(*controls)
        }
        val (netGlyph, _, netLevel, _) = network(context)
        val hero = WallpaperHero(context).apply { action = wallpaper }
        col.add(hero)
        row(hero)
        val pers = MenuRow(context, Glyph.Switches, context.getString(R.string.halo_lite_settings_title), "›", plate = true)
            .apply { action = personalize }
        val homeRow = MenuRow(context, Glyph.Shield, context.getString(R.string.cc_setup_title), "›", plate = true).apply {
            action = { locked { goTo(CcPage.Setup) } }
        }
        actionsRow(pers, homeRow)

        // The round buttons, spread across the panel.
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.pxi(8f), Ui.pxi(6f), Ui.pxi(8f), 0)
            @Suppress("DEPRECATION")
            setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(Ui.FILL); cornerRadius = Ui.px(16f)
            })
        }
        val inputs = RoundButton(context, Glyph.Input, context.getString(R.string.cc_inputs)).apply {
            action = { shortcut(DesktopShortcut.Input) }
        }
        val netButton = RoundButton(context, netGlyph, context.getString(R.string.cc_network)).apply {
            level = netLevel
            action = { shortcut(DesktopShortcut.Network) }
        }
        val settings = RoundButton(context, Glyph.Gear, context.getString(R.string.cc_system_settings)).apply {
            action = {
                locked {
                    if (SystemIntents.openSettings(context)) close()
                    else Toast.makeText(context, R.string.lite_system_settings_unavailable, Toast.LENGTH_LONG).show()
                }
            }
        }
        val cleaner = RoundButton(context, Glyph.Trash, context.getString(R.string.home_clean_background)).apply {
            action = { shortcut(DesktopShortcut.Clean) }
        }
        val power = RoundButton(context, Glyph.Power, context.getString(R.string.halo_power)).apply {
            action = { shortcut(DesktopShortcut.Power) }
        }
        val topButtons = listOf(inputs, netButton, settings, cleaner, power)
        for ((i, button) in topButtons.withIndex()) {
            if (i > 0) buttons.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            buttons.addView(button)
        }
        col.add(buttons, top = 7f)
        row(*topButtons.toTypedArray())

        val showsBrightness = OutputDevice.showsBrightness() && !Brightness.hidden(context)
        val volume = if (OutputDevice.showsVolume(context)) SliderRow(
            context,
            glyph = { if (it <= 0f) Glyph.SpeakerMuted else Glyph.Speaker },
            read = { audio.getStreamVolume(AudioManager.STREAM_MUSIC) to audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) },
            write = { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, AudioManager.FLAG_PLAY_SOUND) },
            shown = { v, _ -> if (v == 0) context.getString(R.string.cc_muted) else v.toString() },
            requireConfirm = showsBrightness,
        ) else null
        val brightness: Control? = if (!showsBrightness) null else if (Brightness.level(context) != null) {
            SliderRow(context, glyph = { Glyph.Sun },
                read = { Math.round((Brightness.level(context) ?: 0f) * 100) to 100 },
                write = { to -> Brightness.adjust(context, if (to > Math.round((Brightness.level(context) ?: 0f) * 100)) 1 else -1) },
                shown = { v, _ -> v.toString() }, step = 5, requireConfirm = volume != null)
        } else {
            MenuRow(context, Glyph.Sun, context.getString(R.string.cc_brightness), null, plate = true)
                .apply { action = { if (Brightness.openPictureSettings(context)) close() } }
        }
        if (volume != null && brightness != null) actionsRow(volume, brightness)
        else (volume ?: brightness)?.let { col.add(it, top = 6f); row(it) }
        actionsRow(
            MenuRow(context, Glyph.Kids, context.getString(R.string.halo_kids_mode), plate = true).apply { action = { kidsToggle(KidsKind.Kids) } },
            MenuRow(context, Glyph.Shield, context.getString(R.string.halo_elders_mode), plate = true).apply { action = { kidsToggle(KidsKind.Elders) } },
            MenuRow(context, Glyph.Photo, context.getString(R.string.lite_shuffle_wallpaper), plate = true).apply { action = { shortcut(DesktopShortcut.Wallpaper) } },
        )
        val colorName = when (LiteSettings.desktopTextColor) {
            1 -> R.string.halo_color_gray
            2 -> R.string.halo_color_black
            else -> R.string.halo_color_white
        }
        val color = MenuRow(context, Glyph.Pencil, context.getString(R.string.halo_desktop_text_color), context.getString(colorName) + " ›", plate = true)
            .apply { action = { goTo(CcPage.Color) } }
        col.add(color, top = 6f)
        row(color)

        // What the TV opens when switched on: easy to forget, and puzzling when it happens.
        bootLabel?.let { name ->
            val boot = MenuRow(context, Glyph.Power, context.getString(R.string.cc_boot), "$name ›").apply { action = { goTo(CcPage.Boot) } }
            col.addView(boot)
            row(boot)
        }

        val support = MenuRow(context, Glyph.Coffee, context.getString(R.string.support_entry), "›", plate = true)
            .apply { action = showSupport }
        col.add(support, top = 6f)
        row(support)

        val updateRow = MenuRow(context, Glyph.Download, context.getString(R.string.lite_update), "›", plate = true).apply {
            action = { goTo(CcPage.Update) }
        }
        updateEntry = updateRow
        val about = MenuRow(context, Glyph.Info, context.getString(R.string.halo_notice_title), plate = true)
            .apply { action = showNotice }
        actionsRow(updateRow, about)

        // Whether Lite is the TV's Home, and the version.
        val status = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.pxi(14f), 0, Ui.pxi(14f), 0) }
        val home = isHome(context)
        status.addView(Dot(context, if (home) Ui.GREEN else 0xFFFF9F0A.toInt()), LinearLayout.LayoutParams(Ui.pxi(7f), Ui.pxi(7f)))
        status.addView(context.label(context.getString(if (home) R.string.cc_home_default else R.string.cc_home_not_default), 11f, 500, Ui.SECONDARY),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = Ui.pxi(8f) })
        status.addView(context.label("Halo TV " + version(context).substringBefore('-') + " · Lite", 11f, 500, Ui.TERTIARY))
        col.add(status, top = 8f)
    }

    private fun setupHome() {
        fun action(title: Int, glyph: Glyph, block: () -> Unit) {
            val button = MenuRow(context, glyph, context.getString(title), "›", plate = true).apply {
                action = { locked(block) }
            }
            col.add(button, top = 6f)
            row(button)
        }
        fun explanation(text: String) {
            col.add(context.label(text, 13f, 400, Ui.SECONDARY).apply {
                setSingleLine(false)
                ellipsize = null
            }, top = 10f)
        }
        fun permissionPage(intent: Intent) {
            val info = runCatching { context.packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo }.getOrNull()
            if (info != null && info.exported && (info.permission == null ||
                context.checkCallingOrSelfPermission(info.permission) == android.content.pm.PackageManager.PERMISSION_GRANTED)) open(intent)
            else Toast.makeText(context, R.string.halo_setup_no_entry, Toast.LENGTH_LONG).show()
        }
        action(R.string.cc_setup_title, Glyph.ChevronLeft) { goTo(CcPage.Main) }
        setupStatus = context.label(context.getString(if (isHome(context)) R.string.cc_home_default else R.string.cc_home_not_default), 13f, 500)
        col.add(setupStatus!!, top = 10f)
        guardStatus = context.label("", 13f, 500).apply { setSingleLine(false) }
        col.add(guardStatus!!, top = 6f)
        refreshSetupStatus()
        if (LiteHomeGuard.supported()) {
            action(R.string.lite_guard_open, Glyph.Shield) { permissionPage(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            explanation(context.getString(R.string.lite_guard_hint))
        }
        action(R.string.cc_setup_home, Glyph.Home) {
            if (Build.VERSION.SDK_INT >= 19) permissionPage(Intent(Settings.ACTION_HOME_SETTINGS))
            else if (!SystemIntents.openSettings(context))
                Toast.makeText(context, R.string.halo_setup_no_entry, Toast.LENGTH_LONG).show()
        }
        action(R.string.halo_setup_app_details, Glyph.Gear) {
            permissionPage(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")))
        }
        explanation(context.getString(R.string.halo_setup_vendor_hint))
        explanation(context.getString(R.string.halo_setup_review))
    }

    private fun power() {
        val back = MenuRow(context, Glyph.ChevronLeft, context.getString(R.string.halo_power)).apply { action = { goTo(CcPage.Main) } }
        col.add(back); row(back)
        col.add(note(context, context.getString(if (Build.VERSION.SDK_INT >= 21) R.string.lite_power_help else R.string.lite_power_old)).apply {
            maxLines = 8; setTextColor(0xD9FFFFFF.toInt())
        }, top = 18f)
        if (Build.VERSION.SDK_INT >= 21) {
            val show = MenuRow(context, Glyph.Power, context.getString(R.string.halo_power_continue), "›", plate = true).apply {
                action = {
                    if (!LitePowerService.showMenu()) Toast.makeText(context,
                        if (LitePowerService.connected()) R.string.halo_power_unavailable else R.string.lite_power_enable_hint,
                        Toast.LENGTH_LONG).show()
                }
            }
            col.add(show, top = 18f); row(show)
            val enable = MenuRow(context, Glyph.Shield, context.getString(R.string.lite_power_enable), "›", plate = true).apply {
                action = { runCatching { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { Toast.makeText(context, R.string.halo_power_unavailable, Toast.LENGTH_LONG).show() } }
            }
            col.add(enable, top = 8f); row(enable)
        }
    }

    private fun update() {
        val back = MenuRow(context, Glyph.ChevronLeft, context.getString(R.string.lite_update)).apply {
            action = { goTo(CcPage.Main) }
        }
        col.add(back); row(back)
        col.add(context.label("Halo TV " + version(context).substringBefore('-') + " · Lite", 20f, 600), top = 8f)
        val check = MenuRow(context, Glyph.Globe, context.getString(R.string.lite_online_check), plate = true).apply {
            action = { LiteOnlineUpdates.refreshUploaded(context); LiteOnlineUpdates.check(context, force = true) }
        }
        val online = MenuRow(context, Glyph.Download, context.getString(R.string.lite_online_download), plate = true).apply {
            action = {
                if (LiteOnlineUpdates.available == null) LiteOnlineUpdates.check(context, force = true)
                else LiteOnlineUpdates.download(context)
            }
        }
        onlineButton = online
        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(check, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = Ui.pxi(4f) })
        actions.addView(online, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = Ui.pxi(4f) })
        col.add(actions, top = 10f); row(check, online)
        val auto = MenuRow(context, Glyph.Download, context.getString(R.string.halo_auto_update), plate = true).apply {
            trailing = context.getString(if (LiteOnlineUpdates.autoDownload) R.string.st_on else R.string.st_off)
            action = {
                LiteOnlineUpdates.chooseAutoDownload(context, !LiteOnlineUpdates.autoDownload)
                trailing = context.getString(if (LiteOnlineUpdates.autoDownload) R.string.st_on else R.string.st_off)
                invalidate()
            }
        }
        col.add(auto, top = 8f); row(auto)
        col.add(note(context, context.getString(R.string.halo_auto_update_hint)).apply { maxLines = 3 }, top = 4f)
        updateStatus = note(context, "").apply { maxLines = 4; setTextColor(0xD9FFFFFF.toInt()) }
        col.add(updateStatus!!, top = 8f)
        releaseNotes = note(context, "").apply { maxLines = 6; setTextColor(0xD9FFFFFF.toInt()) }
        col.add(releaseNotes!!, top = 8f)
        val manual = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        manual.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            add(context.label(context.getString(R.string.lite_online_manual), 15f, 600))
            add(note(context, context.getString(R.string.lite_online_steps)).apply { maxLines = 10; setTextColor(0xD9FFFFFF.toInt()) }, top = 8f)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = Ui.pxi(10f) })
        manual.addView(LitePhoneCard(context, compact = true), LinearLayout.LayoutParams(Ui.pxi(142f), -2))
        col.add(manual, top = 14f)
        val install = MenuRow(context, Glyph.Download, context.getString(R.string.lite_update_install), plate = true).apply {
            action = {
                if (LiteOnlineUpdates.ready) {
                    if (!LiteUpdate.install(context)) Toast.makeText(context, R.string.lite_update_failed, Toast.LENGTH_LONG).show()
                } else {
                    LiteOnlineUpdates.refreshUploaded(context)
                    Toast.makeText(context, R.string.lite_update_empty, Toast.LENGTH_LONG).show()
                }
            }
        }
        pendingButton = install
        col.add(install, top = 10f); row(install)
        refreshUpdateUi()
        post { LiteOnlineUpdates.check(context) }
    }

    private fun refreshUpdateUi() {
        val updates = LiteOnlineUpdates
        updateEntry?.apply {
            text = context.getString(if (updates.available != null) R.string.lite_online_new else R.string.lite_update)
            invalidate()
        }
        onlineButton?.apply {
            text = when (updates.state) {
                LiteOnlineUpdates.State.Downloading -> context.getString(R.string.lite_online_progress, updates.percent)
                LiteOnlineUpdates.State.Ready -> context.getString(R.string.lite_update_install)
                else -> context.getString(R.string.lite_online_download)
            }
            action = {
                when {
                    updates.state == LiteOnlineUpdates.State.Downloading -> Unit
                    updates.ready -> if (!LiteUpdate.install(context)) Toast.makeText(context, R.string.lite_update_failed, Toast.LENGTH_LONG).show()
                    updates.available != null -> updates.download(context)
                    else -> updates.check(context, force = true)
                }
            }
            invalidate()
        }
        pendingButton?.apply {
            trailing = if (updates.ready) "✓" else "›"
            invalidate()
        }
        updateStatus?.text = when (updates.state) {
            LiteOnlineUpdates.State.Idle -> context.getString(R.string.lite_online_hint)
            LiteOnlineUpdates.State.Checking -> context.getString(R.string.lite_online_checking)
            LiteOnlineUpdates.State.Current -> context.getString(R.string.lite_online_current)
            LiteOnlineUpdates.State.Available -> context.getString(R.string.lite_online_offer, updates.available?.version.orEmpty())
            LiteOnlineUpdates.State.Failed -> context.getString(R.string.lite_online_failed)
            LiteOnlineUpdates.State.Downloading -> context.getString(R.string.lite_online_progress, updates.percent)
            LiteOnlineUpdates.State.Ready -> context.getString(R.string.lite_online_ready)
            LiteOnlineUpdates.State.DownloadFailed -> context.getString(when (updates.failure) {
                "no_space" -> R.string.lite_online_space
                "wrong_app", "wrong_variant", "wrong_signature", "checksum", "unsupported", "not_newer" -> R.string.lite_online_invalid
                else -> R.string.lite_online_failed
            })
        }
        releaseNotes?.apply {
            val notes = updates.available?.notes.orEmpty().replace(Regex("(?m)^#+\\s*"), "").replace("**", "").trim()
            visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
            text = notes.take(1200)
        }
    }

    private fun color() {
        val back = MenuRow(context, Glyph.ChevronLeft, context.getString(R.string.halo_desktop_text_color))
            .apply { action = { goTo(CcPage.Main) } }
        col.addView(back); row(back)
        listOf(0 to R.string.halo_color_white, 1 to R.string.halo_color_gray, 2 to R.string.halo_color_black).forEach { (value, label) ->
            val choice = MenuRow(context, if (LiteSettings.desktopTextColor == value) Glyph.Check else Glyph.Pencil, context.getString(label))
                .apply { action = { LiteSettings.chooseDesktopTextColor(value); colorChanged(); goTo(CcPage.Main) } }
            col.add(choice, top = 6f); row(choice)
        }
    }

    /** What the TV starts on: an app is chosen from its tile's menu; here it shows, and "nothing" clears it. */
    private fun boot() {
        val back = MenuRow(context, Glyph.ChevronLeft, context.getString(R.string.cc_boot)).apply { action = { goTo(CcPage.Main) } }
        col.addView(back)
        row(back)
        col.add(context.label(context.getString(R.string.cc_inputs_boot), 13f, 600).apply { setPadding(Ui.pxi(14f), 0, 0, 0) }, top = 10f)
        val none = MenuRow(context, if (bootLabel == null) Glyph.Check else Glyph.Power, context.getString(R.string.cc_inputs_boot_none)).apply { action = clearBoot }
        col.add(none, top = 6f)
        row(none)
        bootLabel?.let { name ->
            val app = MenuRow(context, Glyph.Check, name)
            col.addView(app)
            row(app)
        }
    }

    /** Direct ports where known, plus native picker/settings routes for firmware-only inputs. */
    private fun inputs() {
        val back = MenuRow(context, Glyph.ChevronLeft, context.getString(R.string.cc_inputs)).apply { action = { goTo(CcPage.Main) } }
        col.addView(back)
        row(back)
        for ((label, intent) in SystemIntents.xiaomiInputs(context)) {
            val input = MenuRow(context, Glyph.Input, label).apply { action = { open(intent) } }
            col.add(input, top = 6f)
            row(input)
        }
        col.add(note(context, context.getString(R.string.lite_inputs_help)), top = 12f)
        val native = MenuRow(context, Glyph.Input, context.getString(R.string.lite_inputs_native)).apply {
            action = { if (SystemIntents.openInputPicker(context)) close() else noInputs() }
        }
        col.add(native, top = 8f)
        row(native)
        val settings = MenuRow(context, Glyph.Gear, context.getString(R.string.lite_inputs_settings)).apply {
            action = {
                locked {
                    if (SystemIntents.openSettings(context)) close()
                    else Toast.makeText(context, R.string.lite_system_settings_unavailable, Toast.LENGTH_LONG).show()
                }
            }
        }
        col.add(settings, top = 6f)
        row(settings)
    }

    companion object {
        /** The network's glyph, name and Wi-Fi level, and whether a VPN is up, as the full app's status pill shows them. */
        fun network(context: Context): NetStatus {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            @Suppress("DEPRECATION")
            val info = runCatching { cm.activeNetworkInfo }.getOrNull()
            @Suppress("DEPRECATION")
            return when {
                info == null || !info.isConnected -> NetStatus(Glyph.Offline, context.getString(R.string.net_offline), 0f)
                info.type == ConnectivityManager.TYPE_ETHERNET -> NetStatus(Glyph.Ethernet, context.getString(R.string.net_ethernet), 1f, vpnUp(cm))
                else -> {
                    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    val conn = runCatching { wifi?.connectionInfo }.getOrNull()
                    val level = conn?.let { WifiManager.calculateSignalLevel(it.rssi, 3) / 2f } ?: 1f
                    val ssid = conn?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && !it.contains("unknown ssid") }
                    NetStatus(Glyph.Wifi, ssid ?: context.getString(R.string.net_wifi), level, vpnUp(cm))
                }
            }
        }

        /**
         * Before Android 5.0 a VPN is no network of its own to ConnectivityManager, only an interface:
         * tun for VpnService apps, ppp for the built-in PPTP/L2TP. From 5.0 also by its transport.
         */
        private fun vpnUp(cm: ConnectivityManager): Boolean {
            if (Build.VERSION.SDK_INT >= 21 && runCatching {
                    cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
                }.getOrDefault(false)) return true
            return runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { it.isUp && (it.name.startsWith("tun") || it.name.startsWith("ppp")) }
            }.getOrDefault(false)
        }

        fun isHome(context: Context): Boolean = LiteHomeGuard.isDefaultHome(context)

        fun version(context: Context): String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }
}

data class NetStatus(val glyph: Glyph, val name: String, val level: Float, val vpn: Boolean = false)

/** A caption under a group or a list: tertiary, up to three lines. */
fun note(context: Context, text: String): TextView = TextView(context).apply {
    this.text = text
    setTextColor(Ui.TERTIARY); textPx(11f); typeface = Ui.font(500)
    maxLines = 3; ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
    setLineSpacing(Ui.px(2f), 1f)
}

/** A glyph as a plain view. */
class GlyphView(context: Context, private val glyph: Glyph, private val size: Float, private val color: Int, private val level: Float = 1f) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(Ui.pxi(size), Ui.pxi(size))
    override fun onDraw(canvas: Canvas) = canvas.drawBitmap(Glyphs.image(glyph, Ui.pxi(size), color, level), 0f, 0f, paint)
}

private class Dot(context: Context, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        paint.color = color
        canvas.drawCircle(width / 2f, height / 2f, width / 2f, paint)
    }
}

/**
 * A tile's menu, as the full app's AppMenu: a glass card 250 wide, under the tile when the whole
 * menu fits below it, else above, the app's name over glyph rows.
 */
class TileMenu(context: Context, close: () -> Unit, title: String, anchor: RectF, rows: List<MenuRow>) : Sheet(context, close) {
    init {
        val w = Ui.px(250f)
        val panel = GlassBox(context, 20f)
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.pxi(8f), Ui.pxi(8f), Ui.pxi(8f), Ui.pxi(8f)) }
        col.addView(context.label(title, 15f, 600), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = Ui.pxi(14f); rightMargin = Ui.pxi(14f); topMargin = Ui.pxi(8f); bottomMargin = Ui.pxi(6f)
        })
        for (r in rows) { col.addView(r); row(r) }
        panel.addView(col)
        val x = anchor.left.coerceIn(Ui.px(24f), (Ui.screenW - w - Ui.px(24f)).coerceAtLeast(Ui.px(24f)))
        addView(panel, LayoutParams(w.toInt(), LayoutParams.WRAP_CONTENT).apply { leftMargin = x.toInt() })
        panel.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                panel.viewTreeObserver.removeOnPreDrawListener(this)
                val gap = Ui.px(18f)
                // Under the tile when the whole menu fits there, as the full app's AppMenu.
                val below = anchor.bottom + gap + panel.height <= Ui.screenH - Ui.px(24f)
                val y = if (below) anchor.bottom + gap else anchor.top - gap - panel.height
                // Placed by layout, so its glass is baked from where it stays.
                (panel.layoutParams as LayoutParams).topMargin = y.coerceAtLeast(Ui.px(24f)).toInt()
                panel.requestLayout()
                // The menu grows out of the tile, as in the full app.
                panel.pivotX = (anchor.centerX() - x).coerceIn(0f, w)
                panel.pivotY = if (below) 0f else panel.height.toFloat()
                if (panel.isHardwareAccelerated) {
                    panel.alpha = 0f; panel.scaleX = 0.92f; panel.scaleY = 0.92f
                    panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).start()
                }
                // Not this frame: it would show the menu at the top for one frame before its place.
                return false
            }
        })
        focusFirst()
    }
}

/**
 * Personalize, as the full app's WallpaperSheet, row for row: a glass sheet from the bottom, the
 * wallpaper cards, then tvOS-style groups of setting rows (how Home is laid out, the clock, how the
 * remote feels, the screensaver, the weather, the parental PIN) with a note under each that
 * follows the focused row; on the right, the QR code of the phone page. Rows that only some
 * choices have come and go, so the rows are made again after every choice, focus kept in place.
 */
class Personalize(
    context: Context,
    close: () -> Unit,
    private val hiddenCount: Int,
    private val onWallpaper: (String) -> Unit,
    private val onLayout: () -> Unit,
    private val onHidden: () -> Unit,
    private val onHomeLock: (Boolean) -> Unit,
    private val onBing: () -> Unit,
    private val onAbout: () -> Unit,
    private val onSaverNow: () -> Unit,
    private val onPin: (Boolean) -> Unit,
    initialTab: Int = 7,
    private val onKids: () -> Unit = {},
) : Sheet(context, close) {
    private val col = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.pxi(12f), Ui.pxi(12f), Ui.pxi(12f), Ui.pxi(24f))
    }
    private val hints = HashMap<Control, Pair<String?, TextView>>()
    private val cardNotes = HashMap<Thumb, String?>()
    private var cardNote: TextView? = null
    private val nav = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val phoneCard = LitePhoneCard(context)
    private val media = initialTab == 0 || initialTab == 3
    private var saverPicker: LocalSaverPicker? = null
    private fun selectSaverMedia(video: Boolean) {
        if (saverPicker != null) return
        val picker = LocalSaverPicker(context, {
            saverPicker?.let { removeView(it) }; saverPicker = null; refreshChips()
        }, video)
        saverPicker = picker
        addView(picker, FrameLayout.LayoutParams(-1, -1))
        picker.focusFirst()
    }
    private var localWallpapers = false
    private var tab = initialTab
    private var visibleTabs = emptyList<Int>()
    private var navCount = 0

    /** How much of the screen's bottom the sheet hides whole once in: its height less its round top corners. */
    val covers = Ui.screenH

    @Volatile private var thumbnailGeneration = 0
    private var thumbnailTask: java.util.concurrent.Future<*>? = null

    init {
        setBackgroundColor(0xFF1D2A3A.toInt())
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.pxi(LiteSettingsGeometry.OUTER), Ui.pxi(24f), Ui.pxi(LiteSettingsGeometry.OUTER), Ui.pxi(24f))
        }
        addView(inner, LayoutParams(-1, -1))
        val left = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.pxi(10f), Ui.pxi(16f), Ui.pxi(10f), Ui.pxi(12f))
            @Suppress("DEPRECATION")
            setBackgroundDrawable(fixedSettingsPlate())
        }
        inner.addView(left, LinearLayout.LayoutParams(Ui.pxi(LiteSettingsGeometry.NAV), -1))
        left.add(context.label(string(if (media) R.string.lite_wallpaper_saver else R.string.halo_lite_settings_title), 22f, 600, display = true).apply {
            setSingleLine(false); maxLines = 2
            setPadding(Ui.pxi(6f), 0, Ui.pxi(6f), Ui.pxi(12f))
        })
        left.addView(nav)
        val viewportView = Viewport(context)
        @Suppress("DEPRECATION")
        viewportView.setBackgroundDrawable(fixedSettingsPlate())
        inner.addView(viewportView, LinearLayout.LayoutParams(0, -1, 1f).apply {
            leftMargin = Ui.pxi(LiteSettingsGeometry.GAP); rightMargin = Ui.pxi(LiteSettingsGeometry.GAP)
        })
        viewportView.addView(col, LayoutParams(-1, -2))
        scroller = col
        viewport = Ui.screenH - Ui.pxi(48f)
        inner.addView(phoneCard, LinearLayout.LayoutParams(Ui.pxi(LiteSettingsGeometry.PHONE), -1))

        onFocusMoved = { c ->
            hints[c]?.let { (hint, view) -> view.text = hint ?: view.tag as? String ?: "" }
            if (c is Thumb) {
                cardNote?.text = cardNotes[c] ?: ""
            }
        }
        build()
        focusFirst(visibleTabs.indexOf(tab).coerceAtLeast(0))
    }

    override fun onKey(e: android.view.KeyEvent): Boolean {
        saverPicker?.let { return it.onKey(e) }
        if (tab == 0 && localWallpapers && e.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (e.action == android.view.KeyEvent.ACTION_UP) { localWallpapers = false; col.translationY = 0f; build(); focusFirst(navCount) }
            return true
        }
        if (position.first < navCount && (e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP || e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (e.action == android.view.KeyEvent.ACTION_DOWN) {
                val delta = if (e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                switchTab(visibleTabs[(position.first + delta).coerceIn(0, navCount - 1)])
            }
            return true
        }
        if (e.action == android.view.KeyEvent.ACTION_DOWN && e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && position.first < navCount) {
            focusFirst(navCount)
            return true
        }
        if (e.action == android.view.KeyEvent.ACTION_DOWN && e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT && position.first >= navCount && position.second == 0) {
            focusFirst(visibleTabs.indexOf(tab).coerceAtLeast(0))
            return true
        }
        return super.onKey(e)
    }

    private fun switchTab(index: Int) {
        if (tab == index) return
        tab = index
        if (index != 0) localWallpapers = false
        col.animate().cancel()
        col.translationY = 0f
        build()
        focusFirst(visibleTabs.indexOf(index).coerceAtLeast(0))
    }

    /** After a choice here or on the phone page: the rows again, focus where it was. */
    fun refreshChips() {
        val (r, c) = position
        build()
        focusFirst(r, c)
    }

    /** New daily photos or photos from the phone: their cards too. */
    fun wallpapersChanged() {
        faces.evictAll()
        refreshChips()
    }

    // ---- the rows ----

    override fun onDetachedFromWindow() {
        thumbnailGeneration++
        thumbnailTask?.cancel(false)
        thumbnailTask = null
        super.onDetachedFromWindow()
    }

    private fun build() {
        thumbnailGeneration++
        thumbnailTask?.cancel(false)
        phoneCard.visibility = if (!media && tab == 6) View.GONE else View.VISIBLE
        col.removeAllViews()
        nav.removeAllViews()
        clearRows()
        hints.clear()
        cardNotes.clear()
        val sections = (if (media) listOf(
            Triple(Glyph.Photo, string(R.string.halo_lite_wallpaper), 0),
            Triple(Glyph.Moon, string(R.string.wp_screensaver), 3),
        ) else listOf(
            Triple(Glyph.Home, string(R.string.lite_category_appearance), 7),
            Triple(Glyph.Folder, string(R.string.lite_category_apps), 1),
            Triple(Glyph.Calendar, string(R.string.halo_lite_clock_weather), 2),
            Triple(Glyph.Switches, string(R.string.lite_category_remote), 4),
            Triple(Glyph.Shield, string(R.string.lite_family_modes), 5),
            Triple(Glyph.Gear, string(R.string.halo_cat_performance), 8),
            Triple(Glyph.Info, string(R.string.halo_notice_title), 6),
        ))
        visibleTabs = sections.map { it.third }
        for ((glyph, label, index) in sections) {
            val item = MenuRow(context, glyph, label).apply {
                selectedLook = tab == index
                action = { switchTab(index) }
            }
            nav.addView(item, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.pxi(50f)))
            row(item)
        }
        navCount = sections.size
        when (tab) {
            0 -> {
        if (!localWallpapers) {
            col.add(section(R.string.wp_wallpaper), top = 8f)
            val online = MenuRow(context, Glyph.Globe, string(R.string.lite_online_wallpaper), "›", plate = true).apply { action = onBing }
            val local = MenuRow(context, Glyph.Photo, string(R.string.lite_local_wallpaper), "›", plate = true).apply {
                action = { localWallpapers = true; col.translationY = 0f; build(); focusFirst(navCount) }
            }
            col.add(online, top = 6f); row(online)
            col.add(local, top = 10f); row(local)
        } else {
            val back = MenuRow(context, Glyph.ChevronLeft, string(R.string.lite_local_wallpaper), plate = true).apply {
                action = { localWallpapers = false; col.translationY = 0f; build(); focusFirst(navCount) }
            }
            col.add(back, top = 4f); row(back)
            wallpaperRow()
            if (Wallpapers.items.count { it.kind == WallpaperKind.Photo } > 1) group {
                choices(R.string.st_photo_every, string(R.string.st_photo_every_hint),
                    LiteSettings.PHOTO_MINUTES.map { m -> m to when {
                        m >= LiteSettings.DAY_MINUTES -> string(R.string.st_photo_every_day)
                        m >= 60 -> context.getString(R.string.kids_h, m / 60)
                        else -> context.getString(R.string.kids_m, m)
                    } }, LiteSettings.photoMinutes) { LiteSettings.choosePhotoMinutes(it); onLayout() }
            }
        }

            }
            1 -> {
        group {
            choices(R.string.st_layout, string(R.string.st_home_layout_hint), listOf(true to R.string.st_home_one_row, false to R.string.st_home_standard),
                LiteSettings.oneRowHome) { LiteSettings.chooseOneRowHome(it); onLayout() }
            // Two rows show the second row whole; only one row has a peek to hide.
            if (LiteSettings.oneRowHome) choices(R.string.st_peek, string(R.string.st_peek_hint), listOf(true to R.string.st_peek_show, false to R.string.st_peek_hide),
                LiteSettings.peekNextRow) { LiteSettings.choosePeekNextRow(it); onLayout() }
            choices(R.string.st_columns, string(R.string.st_columns_hint), LiteSettings.HOME_COLUMNS.map { it to it.toString() },
                LiteSettings.homeColumns) { LiteSettings.chooseHomeColumns(it); onLayout() }
            choices(R.string.st_plate, string(R.string.st_plate_hint), listOf(true to R.string.st_plate_glass, false to R.string.st_plate_none),
                LiteSettings.homePlate) { LiteSettings.chooseHomePlate(it); onLayout() }
            choices(R.string.halo_dock_corners, null, listOf(false to R.string.halo_dock_corners_round, true to R.string.halo_dock_corners_compact),
                LiteSettings.compactDockCorners) { LiteSettings.chooseCompactDockCorners(it); onLayout() }
            choices(R.string.halo_dock_size, context.getString(R.string.halo_dock_size_hint),
                listOf(0 to R.string.halo_dock_size_small, 1 to R.string.halo_dock_size_default, 2 to R.string.halo_dock_size_large),
                LiteSettings.dockSize) { LiteSettings.chooseDockSize(it); onLayout() }
            choices(R.string.st_names, string(R.string.st_names_hint), listOf(0 to R.string.st_names_focused, 1 to R.string.st_names_all, 2 to R.string.st_names_title),
                LiteSettings.appNameStyle) { LiteSettings.chooseAppNameStyle(it); onLayout() }
            val hidden = Chip(context, if (hiddenCount == 0) string(R.string.st_hidden_none) else context.getString(R.string.st_hidden_count, hiddenCount), { false }, Glyph.ChevronRight)
                .apply { action = onHidden }
            settingRow(R.string.st_hidden_apps, string(R.string.st_hidden_apps_hint), listOf(hidden))
            choices(R.string.st_home_lock, string(R.string.st_home_lock_hint), listOf(false to R.string.st_off, true to R.string.st_on),
                LiteSettings.homeLocked) { if (it != LiteSettings.homeLocked) onHomeLock(it) }
        }
            }
            2 -> {
        group {
            choices(R.string.st_clock, string(R.string.st_clock_hint), listOf(0 to R.string.st_clock_left, 1 to R.string.st_clock_right,
                2 to R.string.halo_clock_center, 3 to R.string.halo_clock_status),
                LiteSettings.clockPosition) { LiteSettings.chooseClockPosition(it); onLayout() }
            choices(R.string.st_clock_size, string(R.string.st_clock_size_hint), listOf(0 to R.string.halo_clock_default, 1 to R.string.halo_clock_large, 2 to R.string.clock_bold),
                LiteSettings.clockSizeMode) { LiteSettings.chooseClockSizeMode(it); onLayout() }
            choices(R.string.lite_greeting, null, listOf(true to R.string.st_on, false to R.string.st_off),
                LiteSettings.showHomeGreeting) { LiteSettings.chooseShowHomeGreeting(it); onLayout() }
            choices(R.string.lite_time, null, listOf(true to R.string.st_on, false to R.string.st_off),
                LiteSettings.showHomeTime) { LiteSettings.chooseShowHomeTime(it); onLayout() }
            choices(R.string.lite_date, null, listOf(true to R.string.st_on, false to R.string.st_off),
                LiteSettings.showHomeDate) { LiteSettings.chooseShowHomeDate(it); onLayout() }
            choices(R.string.show_lunar_date, null, listOf(true to R.string.st_on, false to R.string.st_off),
                LiteSettings.showLunarDate) { LiteSettings.chooseShowLunarDate(it); onLayout() }
            choices(R.string.st_clock_hours, string(R.string.st_clock_hours_hint),
                listOf(ClockHours.System to R.string.st_clock_hours_system, ClockHours.H24 to R.string.st_clock_hours_24, ClockHours.H12 to R.string.st_clock_hours_12),
                LiteSettings.clockHours) { LiteSettings.chooseClockHours(it); onLayout() }
            choices(R.string.wp_weather, null, listOf(true to R.string.st_on, false to R.string.st_off),
                LiteSettings.showWeather) { LiteSettings.chooseShowWeather(it); onLayout() }
            val city = Chip(context, weatherValue().text.toString().take(24), { false }).apply {
                action = { Toast.makeText(context, context.getString(R.string.lite_weather_phone_hint), Toast.LENGTH_LONG).show() }
            }
            settingRow(R.string.wp_weather_city, string(R.string.lite_weather_phone_hint), listOf(city))
        }
        group {
            choices(R.string.halo_device_capacity, null, listOf(true to R.string.st_on, false to R.string.st_off),
                LiteSettings.showDeviceCapacity) { LiteSettings.chooseShowDeviceCapacity(it); onLayout() }
        }
            }
            3 -> {
        col.add(section(R.string.wp_screensaver), top = 22f)
        val mode = Wallpapers.screensaver
        group {
            val kinds = listOf(
                ScreensaverMode.Photos to R.string.ss_photos,
                ScreensaverMode.Videos to R.string.ss_videos,
                ScreensaverMode.OnlinePictures to R.string.lite_online_saver,
                ScreensaverMode.FlipClock to R.string.ss_flip_clock,
            )
            fun hintFor(value: ScreensaverMode): String? = when {
                value == ScreensaverMode.Videos -> string(R.string.ss_videos_hint)
                value == ScreensaverMode.OnlinePictures -> string(R.string.lite_online_saver_hint)
                value == Wallpapers.screensaver && Wallpapers.screensaverFollows -> string(R.string.ss_follow_hint)
                LiteSettings.backStartsScreensaver -> string(R.string.ss_back_hint)
                else -> null
            }
            val chips = kinds.map { (value, label) ->
                Chip(context, string(label), { Wallpapers.screensaver == value }).apply {
                    action = { Wallpapers.chooseScreensaver(value); refreshChips() }
                }
            }
            settingRow(R.string.ss_kind, hintFor(mode), chips)
            val note = checkNotNull(cardNoteView)
            chips.forEachIndexed { index, chip -> hints[chip] = hintFor(kinds[index].first) to note }
            if (mode == ScreensaverMode.Photos || mode == ScreensaverMode.Videos) {
                val video = mode == ScreensaverMode.Videos
                choices(R.string.halo_saver_playback, string(R.string.halo_saver_missing_hint),
                    listOf(false to R.string.halo_saver_all, true to R.string.halo_saver_single),
                    LocalSaverSelection.single(context, video)) { single ->
                    LocalSaverSelection.chooseMode(context, video, single)
                    if (single) post { selectSaverMedia(video) }
                }
                if (LocalSaverSelection.single(context, video)) {
                    val choose = Chip(context, string(R.string.halo_saver_pick), { false }).apply {
                        action = { selectSaverMedia(video) }
                    }
                    settingRow(R.string.halo_saver_pick, null, listOf(choose))
                }
            }
            if (mode == ScreensaverMode.FlipClock) {
                choices(R.string.st_clock_hours, null, listOf(true to R.string.st_clock_hours_24, false to R.string.st_clock_hours_12),
                    LiteSettings.flipClock24Hour) { LiteSettings.chooseFlipClock24Hour(it) }
                choices(R.string.lite_seconds, null, listOf(true to R.string.st_on, false to R.string.st_off),
                    LiteSettings.flipClockSeconds) { LiteSettings.chooseFlipClockSeconds(it) }
                if (LiteSettings.flipClockSeconds) choices(R.string.flip_seconds_style, null,
                    listOf(0 to R.string.flip_seconds_numeric, 1 to R.string.flip_seconds_colon),
                    LiteSettings.flipClockSecondsStyle) { LiteSettings.chooseFlipClockSecondsStyle(it) }
            }
            // The clock screensaver is its clock, and the others show none.
            if (mode == ScreensaverMode.Photos || mode == ScreensaverMode.OnlinePictures) choices(R.string.ss_show_time, string(R.string.ss_show_time_hint),
                listOf(true to R.string.st_on, false to R.string.st_off), LiteSettings.screensaverClock) { LiteSettings.chooseScreensaverClock(it) }
            choices(R.string.ss_delay, null, LiteSettings.screensaverChoices.map { it to if (it == LiteSettings.NEVER) string(R.string.ss_never) else context.getString(R.string.ss_minutes, it) },
                LiteSettings.screensaverMinutes) { LiteSettings.chooseScreensaverMinutes(it) }
            choices(R.string.ss_back, string(R.string.ss_back_choice_hint), listOf(true to R.string.ss_back_on, false to R.string.ss_back_off),
                LiteSettings.backStartsScreensaver) { LiteSettings.chooseBackStartsScreensaver(it) }
        }

            }
            4 -> {
        group {
            choices(R.string.st_focus_style, null,
                listOf(FocusStyle.HighContrast to R.string.st_focus_high, FocusStyle.Standard to R.string.st_focus_standard, FocusStyle.ClassicGlassSlide to R.string.focus_classic_glass_slide),
                LiteSettings.focusStyle, hintOf = { value -> string(when (value) {
                    FocusStyle.HighContrast -> R.string.st_focus_high_hint
                    FocusStyle.ClassicGlassSlide -> R.string.focus_classic_glass_slide_hint
                    else -> R.string.st_focus_standard_hint
                }) },
            ) { LiteSettings.chooseFocusStyle(it); onLayout() }
            choices(R.string.st_sounds, null,
                listOf(UiSounds.Tv to R.string.st_sounds_tv, UiSounds.Aerial to R.string.st_sounds_aerial, UiSounds.Soft to R.string.st_sounds_soft, UiSounds.Off to R.string.st_off),
                LiteSettings.uiSounds, hintOf = { value -> when (value) {
                    UiSounds.Tv -> string(R.string.st_sounds_tv_hint)
                    UiSounds.Off -> null
                    else -> string(R.string.st_sounds_hint)
                } },
            ) { LiteSettings.chooseUiSounds(it); Sounds.prepare() }
        }

            }
            8 -> {
                group {
                    choices(R.string.halo_auto_clean_idle, string(R.string.lite_auto_clean_hint),
                        listOf(true to R.string.st_on, false to R.string.st_off),
                        LiteSettings.autoCleanIdle) { LiteSettings.chooseAutoCleanIdle(it) }
                }
            }
            7 -> {
                group {
                    choices(R.string.halo_desktop_text_color, null,
                        listOf(0 to R.string.halo_color_white, 1 to R.string.halo_color_gray, 2 to R.string.halo_color_black),
                        LiteSettings.desktopTextColor) { LiteSettings.chooseDesktopTextColor(it); onLayout() }
                    choices(R.string.settings_icon_position, null,
                        listOf(0 to R.string.settings_icon_left, 1 to R.string.settings_icon_right, 2 to R.string.settings_icon_upper_right),
                        LiteSettings.settingsIconPosition) { LiteSettings.chooseSettingsIconPosition(it); onLayout() }
                    choices(R.string.settings_icon_visibility, string(R.string.settings_icon_fade_hint),
                        listOf(0 to R.string.settings_icon_always, 1 to R.string.settings_icon_fade, 2 to R.string.settings_icon_hidden),
                        LiteSettings.settingsIconVisibility) { LiteSettings.chooseSettingsIconVisibility(it); onLayout() }
                    val shortcutChips = DesktopShortcut.entries.map { shortcut ->
                        Chip(context, string(shortcut.label), { shortcut in LiteSettings.desktopShortcuts }, settingOption = true).apply {
                            action = {
                                if (LiteSettings.toggleShortcut(shortcut)) {
                                    onLayout()
                                    refreshChips()
                                } else Toast.makeText(context, R.string.lite_shortcuts_hint, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    settingRow(R.string.lite_shortcuts, string(R.string.lite_shortcuts_hint), shortcutChips)
                }
            }
            6 -> {
                val pairs = listOf(
                    R.string.halo_notice_body to R.string.bing_source_notice,
                    R.string.halo_free_notice to R.string.halo_project_links_body,
                )
                for ((left, right) in pairs) {
                    val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    val cards = listOf(left, right).mapIndexed { index, id ->
                        ReadingCard(context, string(id), padding = 9f).also { card ->
                            line.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (index > 0) leftMargin = Ui.pxi(10f)
                            })
                        }
                    }
                    col.add(line, top = 8f)
                    row(*cards.toTypedArray())
                }
            }
            else -> {
        // The last row: one row says what it is; a title over it would only repeat it.
        group(string(R.string.st_pin_hint)) {
            choices(R.string.st_pin, null, listOf(false to R.string.st_pin_off, true to R.string.st_pin_on), LiteSettings.pinSet) { on ->
                if (LiteSettings.pinSet != on) onPin(on)
            }
            val kids = Chip(context, string(when {
                !Kids.enabled -> R.string.st_off
                Kids.kind == KidsKind.Kids -> R.string.kids_kind_kids
                else -> R.string.kids_kind_elders
            }), { false }, Glyph.ChevronRight).apply { action = onKids }
            settingRow(R.string.st_kids, string(R.string.st_kids_hint), listOf(kids))
        }
            }
        }
    }

    private fun string(id: Int) = context.getString(id)

    private fun section(title: Int) = context.label(context.getString(title), 15f, 600).apply { setPadding(Ui.pxi(4f), 0, 0, Ui.pxi(10f)) }

    /** The rows of one group being made: the card they go in, and its note. */
    private var card: LinearLayout? = null
    private var cardNoteView: TextView? = null
    private var firstInCard = true

    /**
     * A card of setting rows, as in tvOS Settings (white at 5%, corners 16), with one note under it
     * that follows the focused row, or says [note] when that row has none.
     */
    private fun group(note: String? = null, rows: () -> Unit) {
        val box = object : LinearLayout(context) {
            private val tint = Shapes.Tint()
            init { orientation = VERTICAL; setWillNotDraw(false) }
            override fun onDraw(canvas: Canvas) {
                if (width > 0 && height > 0) tint.draw(canvas, Shapes.mask(width, height, Ui.px(16f)), 0f, 0f, 0x0DFFFFFF)
            }
        }
        val noteView = note(context, note ?: "").apply {
            maxLines = 2
            tag = note
            setPadding(Ui.pxi(16f), Ui.pxi(7f), Ui.pxi(16f), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.pxi(38f))
        }
        card = box; cardNoteView = noteView; firstInCard = true
        rows()
        col.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(noteView)
        card = null
    }

    /**
     * One row: the setting's name on the left, its chips (or a [value]) on the right, a hairline
     * above all but the first. Its chips make one row of the remote's focus.
     */
    private fun settingRow(label: Int, hint: String?, controls: List<Control>, value: View? = null) {
        val box = card ?: return
        if (!firstInCard) box.addView(View(context).apply { setBackgroundColor(Ui.HAIRLINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { leftMargin = Ui.pxi(18f) })
        firstInCard = false
        // A fixed label column keeps every option row aligned; wrap before the focus can clip.
        val contentWidth = LiteSettingsGeometry.contentWidth().coerceAtLeast(Ui.pxi(220f))
        val capacity = (contentWidth - Ui.pxi(138f)).coerceAtLeast(Ui.pxi(100f))
        val chunks = ArrayList<MutableList<Control>>()
        var used = 0
        for (control in controls) {
            control.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val needed = control.measuredWidth + Ui.pxi(6f)
            if (chunks.isEmpty() || (chunks.last().isNotEmpty() && used + needed > capacity)) {
                chunks.add(ArrayList()); used = 0
            }
            chunks.last().add(control); used += needed
        }
        if (chunks.isEmpty()) chunks.add(ArrayList())
        chunks.forEachIndexed { index, chunk ->
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.pxi(14f), 0, Ui.pxi(14f), 0)
            }
            line.addView(context.label(if (index == 0) context.getString(label) else "", 13f, 500).apply {
                setSingleLine(false); maxLines = 2; gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(Ui.pxi(110f), -2))
            for (control in chunk) {
                line.addView(control, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = Ui.pxi(6f) })
                hints[control] = hint to cardNoteView!!
            }
            if (index == 0) value?.let { line.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = Ui.pxi(8f) }) }
            box.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.pxi(58f)))
            if (chunk.isNotEmpty()) row(*chunk.toTypedArray())
        }
    }

    /** A row of chips for one of a few values; [labels] are string ids or the text itself. */
    private fun <T> choices(
        label: Int, hint: String?, labels: List<Pair<T, Any>>, current: T,
        hintOf: ((T) -> String?)? = null,
        choose: (T) -> Unit,
    ) {
        val chips = labels.map { (v, text) ->
            Chip(context, if (text is Int) string(text) else text.toString(), { current == v }, settingOption = true).apply {
                action = { if (current != v) { choose(v); refreshChips() } }
            }
        }
        settingRow(label, hint, chips)
        if (hintOf != null) {
            val note = checkNotNull(cardNoteView)
            chips.forEachIndexed { index, chip -> hints[chip] = hintOf(labels[index].first) to note }
        }
    }

    /** Where the weather is for and what it is now; the city is set on the phone page. */
    private fun weatherValue(): TextView {
        val w = Weather.now
        val text = if (w != null) {
            val kind = string(when (w.kind) {
                Weather.Kind.Clear -> R.string.wx_clear
                Weather.Kind.PartlyCloudy -> R.string.wx_partly_cloudy
                Weather.Kind.Cloudy -> R.string.wx_cloudy
                Weather.Kind.Fog -> R.string.wx_fog
                Weather.Kind.Rain -> R.string.wx_rain
                Weather.Kind.Snow -> R.string.wx_snow
                Weather.Kind.Thunder -> R.string.wx_thunder
            })
            listOfNotNull(Weather.place, context.getString(R.string.weather_temperature, w.celsius) + " $kind").joinToString(" · ")
        } else string(R.string.wp_weather_none)
        return context.label(text, 14f, 500, Ui.SECONDARY)
    }

    // ---- wallpaper cards ----

    /**
     * Every wallpaper in one row, in the full app's order: Bing's photo of the day, the owner's
     * photos (with "every day another" from two up), a few of the built-in pictures. Past daily
     * photos and the other built-ins only when one of them is the current choice.
     */
    private fun cards(): List<Wallpaper> {
        val items = Wallpapers.items
        val selected = Wallpapers.selectedId
        return buildList {
            val photos = items.filter { it.kind == WallpaperKind.Photo }
            if (photos.size > 1) add(Wallpaper(Wallpapers.ROTATE_PHOTOS, WallpaperKind.Photo, string(R.string.wp_photos_rotate)))
            addAll(photos)
            addAll(items.filter { it.kind == WallpaperKind.Builtin })
        }
    }

    private fun wallpaperRow() {
        val wallpapers = cards()
        val thumbs = ArrayList<Thumb>()
        wallpapers.chunked(3).forEach { group ->
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(Ui.pxi(5f), Ui.pxi(5f), Ui.pxi(5f), Ui.pxi(5f))
            }
            val focusRow = ArrayList<Thumb>()
            group.forEach { wp ->
                val t = Thumb(context, wp.title, cardWidth = 145f, cardHeight = 82f) { Wallpapers.selectedId == wp.id }
                t.action = {
                    Wallpapers.select(wp.id)
                    for (other in thumbs) other.invalidate()
                    onWallpaper(wp.id)
                }
                faces.get("${Wallpapers.previewKey(wp.id)}:${Ui.pxi(168f)}:${Ui.pxi(94f)}")?.let { t.picture = it }
                line.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (focusRow.isNotEmpty()) leftMargin = Ui.pxi(8f)
                })
                thumbs += t; focusRow += t
                cardNotes[t] = when {
                    wp.id == Wallpapers.LATEST_DAILY -> string(R.string.wp_daily_note)
                    wp.id == Wallpapers.ROTATE_PHOTOS -> string(R.string.wp_photos_rotate_note)
                    wp.kind == WallpaperKind.Photo -> string(R.string.wp_photo_note)
                    wp.kind == WallpaperKind.Daily -> wp.caption
                    else -> null
                }
            }
            col.addView(line)
            row(*focusRow.toTypedArray())
        }
        cardNote = note(context, "").apply {
            maxLines = 2
            setPadding(Ui.pxi(4f), Ui.pxi(8f), 0, 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.pxi(42f))
        }
        col.addView(cardNote)
        renderThumbs(thumbs.zip(wallpapers).filter { it.first.picture == null })
    }

    /** The cards' pictures, made small in the background with their corners cut, and kept. */
    private fun renderThumbs(todo: List<Pair<Thumb, Wallpaper>>) {
        if (todo.isEmpty()) return
        val w = Ui.pxi(168f); val h = Ui.pxi(94f)
        val generation = thumbnailGeneration
        thumbnailTask = thumbnailWorker.submit {
            for ((t, wp) in todo) {
                if (generation != thumbnailGeneration) break
                val pictureId = Wallpapers.resolve(wp.id)?.id ?: continue
                val key = Wallpapers.previewKey(pictureId)
                val pic = runCatching { Wallpapers.thumbnail(pictureId) }.getOrNull() ?: continue
                if (generation != thumbnailGeneration) break
                val face = Shapes.face(pic, w, h, Ui.px(12f), 0f)
                faces.put("$key:$w:$h", face)
                // Post to the panel, not a detached child whose private queue may retain it.
                post { if (generation == thumbnailGeneration) t.picture = face }
            }
        }
    }

    companion object {
        /** Byte-bounded cache; eviction never recycles a bitmap still displayed by a card. */
        private val faces = WallpaperFaceCache(4 * 1024 * 1024)
        private val thumbnailWorker = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "halo-lite-thumbnails").apply { isDaemon = true }
        }
    }
}

/** Small live layout preview, decoded once when the wallpaper changes. */
private class HaloSettingsPreview(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var picture: Bitmap? = null
    private var loadedId = ""

    init { reload() }

    fun reload() {
        val id = Wallpapers.selectedId
        if (id == loadedId) return
        loadedId = id
        Thread {
            val bitmap = runCatching { Wallpapers.thumbnail(id) }.getOrNull()
            post { if (loadedId == id) { picture = bitmap; invalidate() } }
        }.start()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        paint.color = 0xFF172338.toInt()
        canvas.drawRoundRect(RectF(0f, 0f, w, h), Ui.px(13f), Ui.px(13f), paint)
        picture?.let { image ->
            canvas.save()
            val path = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, w, h), Ui.px(13f), Ui.px(13f), android.graphics.Path.Direction.CW) }
            canvas.clipPath(path)
            canvas.drawBitmap(image, null, RectF(0f, 0f, w, h), paint)
            canvas.restore()
        }
        paint.color = 0xFFFFFFFF.toInt()
        paint.textSize = Ui.px(15f)
        paint.typeface = Ui.font(600)
        canvas.drawText(timeText(context), Ui.px(10f), Ui.px(22f), paint)
        paint.color = 0x77000000
        canvas.drawRoundRect(RectF(Ui.px(6f), h - Ui.px(30f), w - Ui.px(6f), h - Ui.px(5f)), Ui.px(10f), Ui.px(10f), paint)
        val colors = intArrayOf(0xFF3A7AD5.toInt(), 0xFF71B7A2.toInt(), 0xFFEB8B6B.toInt(), 0xFFA88FC5.toInt(), 0xFF6595BD.toInt())
        val gap = Ui.px(4f)
        val left = Ui.px(10f)
        val tileW = (w - left * 2 - gap * 4) / 5f
        for (i in colors.indices) {
            paint.color = colors[i]
            val x = left + i * (tileW + gap)
            canvas.drawRoundRect(RectF(x, h - Ui.px(26f), x + tileW, h - Ui.px(9f)), Ui.px(5f), Ui.px(5f), paint)
        }
    }
}

/** Hidden apps, as a glass card like Control Center: pick one to put it back on Home. */
class HiddenApps(context: Context, close: () -> Unit, apps: List<AppEntry>, unhide: (AppEntry) -> Unit) : Sheet(context, close) {
    init {
        addView(View(context).apply { setBackgroundColor(0x73000000) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val panel = GlassBox(context, 24f)
        addView(panel, LayoutParams(Ui.pxi(320f), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = Ui.pxi(24f); rightMargin = Ui.pxi(32f)
        })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.pxi(8f), Ui.pxi(16f), Ui.pxi(8f), Ui.pxi(12f)) }
        panel.addView(col)
        col.addView(context.label(context.getString(R.string.hidden_title), 19f, 600, display = true), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = Ui.pxi(14f)
        })
        col.addView(context.label(context.getString(if (apps.isEmpty()) R.string.hidden_empty else R.string.hidden_hint), 13f, 500, Ui.SECONDARY),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = Ui.pxi(14f); topMargin = Ui.pxi(6f); bottomMargin = Ui.pxi(8f)
            })
        for (app in apps.take(9)) {
            val r = MenuRow(context, Glyph.EyeSlash, app.label).apply { action = { unhide(app) } }
            col.addView(r)
            row(r)
        }
        focusFirst()
    }
}
