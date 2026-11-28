package app.orchard.tv.ui.home

import androidx.compose.foundation.background

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import android.text.format.DateFormat
import android.graphics.PorterDuff
import android.graphics.Matrix
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import app.orchard.tv.system.DiagLog
import kotlin.math.abs
import kotlin.math.ceil
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.orchard.tv.ui.components.smoothBorder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.TextUnit
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.R
import app.orchard.tv.island.IslandClockBounds
import app.orchard.tv.island.IslandClockPart
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.DesktopShortcut
import app.orchard.tv.settings.ClockHours
import app.orchard.tv.wallpaper.Images
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.NetworkStatus
import app.orchard.tv.ui.components.Dissolve
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.components.frozen
import app.orchard.tv.ui.components.glassEdge
import app.orchard.tv.ui.components.rememberFrostSwap
import app.orchard.tv.ui.components.smoothMask
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.ui.theme.OutfitLight
import app.orchard.tv.ui.theme.OutfitMedium
import app.orchard.tv.ui.theme.OutfitRegular
import app.orchard.tv.wallpaper.Wallpapers

import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.ui.components.diagLayer
import app.orchard.tv.weather.Weather
import app.orchard.tv.weather.WeatherKind
import app.orchard.tv.weather.WeatherNow
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Tick on the minute and refresh immediately after waking or a system clock correction. */
@Composable
fun rememberNow(): State<LocalDateTime> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now = remember { mutableStateOf(LocalDateTime.now()) }
    DisposableEffect(context, lifecycle) {
        fun refresh() { now.value = LocalDateTime.now() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        var registered = false
        fun stop() {
            if (registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                    registered = true
                    refresh()
                }
                Lifecycle.Event.ON_RESUME -> refresh()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        // A minute-long coroutine delay survives standby with its old value on Hisense VIDAA.
        // Adding the observer also dispatches ON_START/ON_RESUME if already in the foreground.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
    return now
}

/**
 * The time, 24- or 12-hour as chosen in Personalize ([ClockHours]). 12-hour time has no AM/PM, as on
 * tvOS and the iPhone's lock screen: the screensaver's clock takes over from Home's, and the two
 * must read the same.
 */
@Composable
fun timeText(now: LocalDateTime): String {
    val context = LocalContext.current
    val hours = AerialSettings.clockHours
    val twelve = remember(context, hours, now) { twelveHour(context, hours) }
    return now.format(if (twelve) clockTwelve else clockTwentyFour)
}

private val clockTwelve = DateTimeFormatter.ofPattern("h:mm")
private val clockTwentyFour = DateTimeFormatter.ofPattern("H:mm")

/** Whether to show 12-hour time: as chosen, or as the TV is set (24-hour where it says nothing). */
fun twelveHour(context: Context, hours: ClockHours): Boolean = when (hours) {
    ClockHours.H24 -> false
    ClockHours.H12 -> true
    ClockHours.System -> runCatching { android.provider.Settings.System.getString(context.contentResolver, android.provider.Settings.System.TIME_12_24) }.getOrNull() == "12"
}

@Composable
fun dateText(now: LocalDateTime): String {
    val locale = Locale.getDefault()
    // zh's best pattern runs the weekday into the date ("M月d日EEEE"); a space keeps them apart.
    val pattern = remember(locale) {
        DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE")
            .replace(Regex("(?<=[^\\s,，'])EEEE"), " EEEE")
            .replace(Regex("EEEE(?=[^\\s,，'])"), "EEEE ")
    }
    // Android's SimpleDateFormat (ICU), not java.time: through desugaring, java.time gave the month
    // its stand-alone form, "23 октябрь" in Russian where a date needs "23 октября".
    val millis = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return SimpleDateFormat(pattern, locale).format(Date(millis))
}

/**
 * The home background, in two states as on tvOS 26. Focus in the top row: the picture itself, with
 * a plate of Liquid Glass under the row ([plate], in px at scroll 0). Focus down in the grid: the
 * whole screen turns to the plate's glass, the picture frosted and milky, not darkened (issue
 * #727: a darkened picture read as another background), so the plate spreads into it.
 *
 * Everything follows [scroll] (the grid's scroll, [collapse] being where the grid has fully come
 * in), so the change is exactly as fast as the movement that causes it. Nothing is blurred live:
 * the plate shows the part of a frosted copy baked small ahead of time (Images.frost) that lies
 * under it, stretched over the screen through a shader; the grid draws that same small glass
 * stretched. At rest a frame is one full-screen draw (plus the plate in the top row); both
 * pictures are drawn only through the middle of the scroll, since each frame that draws both costs
 * a second full-screen fill (Xiaomi MiTV-MFTR0: 90th percentile 20 -> 30 ms when the crossfade
 * ran end to end). Not the sharp picture dimmed by a colour filter instead: stretching the
 * full-size picture each frame made scrolling slower (MFTR0: median 40 -> 65 ms).
 */
@Composable
fun HomeBackground(
    backdrop: ImageBitmap?,
    frosted: ImageBitmap?,
    plate: Rect?,
    scroll: () -> Float,
    collapse: Float,
    /** How far the aerial wallpaper's film shows through (LiveWallpaper): picture and plate give way to it. */
    cover: () -> Float = { 0f },
    /**
     * Shade what shows through as a picture is shaded: an input's picture, which cannot be shaded
     * ahead. A film is not shaded, moving or stopped, nor is its picture (Wallpapers): shaded, the
     * aerials looked grey, and the screensaver carrying the film on was shaded twice (the owner,
     * Xiaomi MiTV-MFTR0).
     */
    shadeMoving: Boolean = false,
    /**
     * How far the film is stopped (0 to 1) with its glass ready ([frosted]) but its frame not yet
     * the picture, which takes a moment more where the frame is decoded again (Xiaomi
     * MiTV-MFTR0). Meanwhile the plate stands over the paused film, so the top row is back on
     * its glass with the rest of Home, the same plate it keeps once the picture is in.
     */
    filmStopped: () -> Float = { 0f },
    /** How far Home has given way to the screensaver carrying its wallpaper on: the plate goes. */
    toSaver: () -> Float = { 0f },
    /**
     * The glass for a moving film (Wallpapers.filmFrost, or [frosted] until it has one): the plate
     * stays over the film on it. Null where the film has none (an input's picture): the plate is
     * the smoke and the lit edge alone.
     */
    filmGlass: ImageBitmap? = null,
    /** The wallpaper's picture unshaded, shown [saverReveal] of the way and [saverPush] into its draw-in. */
    saverImage: ImageBitmap? = null,
    saverReveal: () -> Float = { 0f },
    saverPush: () -> Float = { 0f },
    /** How far Home is lifted on its shelf, apart from [scroll]: the plate goes up with the row, nothing fades. */
    lift: () -> Float = { 0f },
    /** The chosen wallpaper: a new [frosted] of the same one waits for the top row (see Pictures). */
    wallpaper: String? = null,
    /**
     * The film is the aerial wallpaper's, whose glass for where it stopped is ready once
     * [filmStopped]: until then the grid shows [filmGlass], the glass it had while it moved.
     */
    glassAwaitsStop: Boolean = false,
    /** The grid's own glass, where it is not the picture's ([frosted]): the aerial film's (Wallpapers.clipGlass). */
    gridGlass: ImageBitmap? = null,
    onVideoDockTint: ((State<Color>?) -> Unit)? = null,
) {
    val shade = remember { Images.homeShade.asImageBitmap() }
    Box(Modifier.fillMaxSize()) {
        // Over an input's picture, under the pictures: the shading a picture has.
        if (shadeMoving) Canvas(Modifier.fillMaxSize().diagLayer("shade")) {
            val stopped = maxOf(filmStopped(), cover())
            // Deep in the grid its glass covers everything.
            if (stopped < 0.01f || cover() < 0.01f || scroll() > collapse * 0.7f) return@Canvas
            drawImage(shade, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low, alpha = stopped)
        }
        Box(Modifier.fillMaxSize().diagLayer("picture")) {
            // A held grid image belongs to its wallpaper. Reset it on a wallpaper change so an
            // earlier photo cannot reappear over the Follow App glow while focus moves.
            androidx.compose.runtime.key(wallpaper) {
                Pictures(backdrop, gridGlass ?: frosted, filmGlass.takeIf { glassAwaitsStop }, wallpaper, scroll, collapse, cover, filmStopped, toSaver)
            }
        }
        if (saverImage != null) Canvas(Modifier.fillMaxSize()) {
            val a = saverReveal()
            if (a > 0.01f) drawDrawingIn(saverImage, saverPush(), a)
        }
        Box(Modifier.fillMaxSize().diagLayer("plate")) {
            val movingWallpaper = Wallpapers.moves()
            if (movingWallpaper && AerialSettings.plateStyle == 1) {
                VideoLiquidDock(plate, scroll, collapse, lift, toSaver, wallpaper, onVideoDockTint) {
                    if (AerialSettings.lite) null else {
                        val inMotion = filmStopped() < .5f
                        if (!inMotion) frosted ?: gridGlass
                        else {
                            val currentVideoGlass = Wallpapers.filmFrost.takeIf { Wallpapers.isVideo() }
                            currentVideoGlass ?: gridGlass ?: frosted
                        }
                    }
                }
            } else {
                // Where the film's frames cannot be had (Wallpapers.filmGlassless), the plate is the one
                // over a still picture, of the picture's glass, over the film moving or stopped: the
                // picture is the frame decoded where the film was let go, and the film goes on from it
                // (LiveWallpaper.goOnFromPicture; owner, TCL MT5879, issue #1238).
                // Its glass follows the film where frames of it are decoded in the app while it moves
                // ([filmGlass], every 15 s), so it is not the colours of a shot long gone.
                val still = Wallpapers.filmGlassless && Wallpapers.moves() && (frosted ?: backdrop) != null
                val film = filmGlass.takeUnless { Wallpapers.filmGlassless }
                Plate(if (still) filmGlass ?: frosted ?: backdrop else frosted ?: backdrop, film, film != null,
                    Wallpapers.filmGlassless, plate, scroll, collapse, cover, filmStopped, toSaver, lift, still)
            }
        }
    }
}

/**
 * The sharp picture and the grid's glass. A new wallpaper fades in over the old, which stays whole
 * beneath it: crossfaded, the screen dimmed half-way through.
 *
 * The glass the grid shows stays while it shows (issue #727): a new [frosted] of the same
 * [wallpaper] (the aerial film stopped somewhere new: the exact frame's glass a few seconds after
 * it stopped) waits until the glass is out of sight, on the top row, where the plate takes it over
 * with its own fade. A film that has just stopped shows [filmGlass], the glass it had moving, until
 * the glass of where it stopped is in, which is mostly that same frame's (LiveWallpaper): holding
 * the grid's glass back meanwhile showed the film sharp as the grid came in, then frosted.
 */
@Composable
private fun Pictures(
    backdrop: ImageBitmap?,
    frosted: ImageBitmap?,
    filmGlass: ImageBitmap?,
    wallpaper: String?,
    scroll: () -> Float,
    collapse: Float,
    cover: () -> Float,
    filmStopped: () -> Float,
    toSaver: () -> Float,
) {
    // The grid's glass goes as the film carries on into the screensaver, as the apps do: the
    // screensaver over it is see-through, and the film showed frosted under it.
    fun gridGlass(): Float = (((scroll() / collapse).coerceIn(0f, 1f) - 0.3f) / 0.4f).coerceIn(0f, 1f) * (1f - toSaver())
    fun moving(): Boolean = filmGlass != null && cover() > 0.01f && filmStopped() < 0.99f
    var held by remember { mutableStateOf(frosted to wallpaper) }
    LaunchedEffect(frosted, wallpaper) {
        if (wallpaper == held.second) snapshotFlow { gridGlass() < 0.01f || moving() }.first { it }
        held = frosted to wallpaper
    }
    Dissolve(
        targetState = backdrop,
        durationMs = if (Wallpapers.moves()) 0 else 450,
        easing = Motion.EaseOut,
        modifier = Modifier.fillMaxSize(),
        label = "ambient",
    ) { bmp ->
        // In "Follow App" mode there is no frosted copy: the app's light is small and soft
        // already, so it makes the glass itself, changing with it.
        val own = remember(bmp, frosted == null) { bmp?.takeIf { frosted == null }?.let(::plateTinted) }
        Canvas(Modifier.fillMaxSize()) {
            val film = cover()
            // On the top row, the film alone through the window: nothing of Compose's full-screen.
            if (film > 0.99f && scroll() < collapse * 0.3f) return@Canvas
            if (bmp == null) {
                drawRect(Color.Black)
                return@Canvas
            }
            val full = IntSize(size.width.roundToInt(), size.height.roundToInt())
            // The sharp picture and the grid's glass cross only through the middle of the
            // scroll; each end is one full-screen draw.
            val g = gridGlass()
            // Keep the picture behind the grid if its frosted frame has not arrived yet.
            // Otherwise some devices briefly expose the black window while scrolling.
            val glassReady = own != null || held.first != null || filmGlass != null
            if ((g < 0.99f || !glassReady) && film < 0.99f) drawImage(bmp, dstSize = full, filterQuality = FilterQuality.Low, alpha = 1f - film)
            if (own != null && g > 0.01f) drawImage(own, dstSize = full, filterQuality = FilterQuality.Low, alpha = g)
        }
    }
    // The glass of the chosen wallpaper: a new wallpaper fades in, a new glass of the same one is
    // put in only where it does not show.
    AnimatedContent(
        targetState = held,
        contentKey = { it.second },
        transitionSpec = {
            (fadeIn(tween(450, easing = Motion.EaseOut)) togetherWith ExitTransition.KeepUntilTransitionsFinished).using(null)
        },
        modifier = Modifier.fillMaxSize(),
        label = "glass",
    ) { (frost, _) ->
        val glass = remember(frost) { frost?.let(::plateTinted) }
        val moved = remember(filmGlass) { filmGlass?.let(::plateTinted) }
        Canvas(Modifier.fillMaxSize()) {
            val g = gridGlass()
            if (g < 0.01f) return@Canvas
            val src = (if (moving()) moved else null) ?: glass ?: return@Canvas
            drawImage(src, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low, alpha = g)
        }
    }
}

/** Let the actual video show through; only a very light tint follows ambient colour. */
@Composable
private fun VideoLiquidDock(
    plate: Rect?, scroll: () -> Float, collapse: Float, lift: () -> Float,
    toSaver: () -> Float, wallpaper: String?, onTint: ((State<Color>?) -> Unit)?, sample: () -> ImageBitmap?,
) {
    if (plate == null) return
    val corner = if (AerialSettings.compactDockCorners) 28.dp else PlateCorner
    val sampleNow by rememberUpdatedState(sample)
    val lightweight = AerialSettings.lite || LocalReducedMotion.current
    var targetTint by remember(wallpaper, lightweight) { mutableStateOf(NEUTRAL_DOCK_TINT) }
    LaunchedEffect(wallpaper, lightweight) {
        if (lightweight) return@LaunchedEffect
        snapshotFlow { sampleNow() }.collectLatest { image ->
            if (image == null) return@collectLatest
            // Skip transient sources as a panel or a new film prepares its glass.
            delay(400L)
            val target = withContext(Dispatchers.Default) {
                runCatching { dockTintOf(image.asAndroidBitmap()) }.getOrNull()
            } ?: return@collectLatest
            if (dockTintChanged(targetTint, target)) targetTint = target
        }
    }
    val tint = animateColorAsState(Color(targetTint),
        if (lightweight) snap() else tween(1_800, easing = Motion.EaseOut), label = "video-dock-tint")
    if (onTint != null) DisposableEffect(tint, onTint) {
        onTint(tint)
        onDispose { onTint(null) }
    }
    Canvas(Modifier.fillMaxSize()) {
        val y = scroll()
        val rest = 1f - smooth((y / (collapse * .55f)).coerceIn(0f, 1f))
        val alpha = rest * (1f - toSaver())
        if (alpha < .01f) return@Canvas
        val r = plate.translate(0f, -y - lift()).inflate(PlateSwell.toPx() * (1f - rest))
        val radius = corner.toPx()
        drawRoundRect(tint.value.copy(alpha = VIDEO_DOCK_FILL_ALPHA * alpha), r.topLeft, r.size, CornerRadius(radius))
        val rule = 1.dp.toPx()
        val stroke = r.deflate(rule)
        if (stroke.width > 0f && stroke.height > 0f) {
            drawRoundRect(Color.White.copy(alpha = .28f * alpha), stroke.topLeft, stroke.size,
                CornerRadius((radius - rule).coerceAtLeast(0f)), style = Stroke(rule))
        }
    }
}

/**
 * The plate under the top row, one layer over whatever is behind it: the picture, or the film
 * once stopped. It gives way only to a moving film, so the swap from the paused film to its
 * picture leaves it as it is. A new glass fades in over the old one, which stays whole beneath
 * it: two plates fading against each other let what is behind show through halfway.
 *
 * Under it, while a film moves, the film's plate ([film]): a film under the window cannot be
 * blurred, so a small key frame of it, frosted, a few seconds old (LiveWallpaper), lies
 * [FILM_FROST] of the way over the film, and a smoke tint and the lit edge over both. The film
 * shows through moving, so the frame's lag reads as the glass's softness. With no [film] (an
 * input's picture) only the smoke and the edge. Drawn only as the plate
 * moves or a new frame fades in, every [GLASS_EVERY_MS]: the film plays with Compose all but still.
 */
@Composable
private fun Plate(glass: ImageBitmap?, film: ImageBitmap?, filmPlate: Boolean, deepSmoke: Boolean, plate: Rect?, scroll: () -> Float, collapse: Float, cover: () -> Float, filmStopped: () -> Float, toSaver: () -> Float, lift: () -> Float, stillOverFilm: Boolean = false) {
    val corner = if (AerialSettings.compactDockCorners) 28.dp else PlateCorner
    var shown by remember { mutableStateOf(glass) }
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    val swap = remember { Animatable(1f) }
    fun visibility(): Float {
        val rest = 1f - smooth(((scroll() / collapse).coerceIn(0f, 1f) / 0.55f).coerceIn(0f, 1f))
        // [stillOverFilm]: the still plate over the film too, moving or not.
        return rest * (if (stillOverFilm) 1f else 1f - cover() * (1f - filmStopped())) * (1f - toSaver())
    }
    LaunchedEffect(glass) {
        if (glass === shown) return@LaunchedEffect
        // Not on screen (a moving film, or the grid): the new glass simply takes over. Faded in
        // over the old one, a plate appearing for a stopped film would flash the last film's colours.
        if (visibility() < 0.05f) {
            shown = glass
            under = null
            swap.snapTo(1f)
            return@LaunchedEffect
        }
        under = shown.takeIf { swap.value > 0.5f } ?: under
        shown = glass
        swap.snapTo(0f)
        swap.animateTo(1f, tween(450, easing = Motion.EaseOut))
        under = null
    }
    // Each glass and each new frame is baked off the main thread. Baked while drawing, the film's
    // frames held up a frame every few seconds (Xiaomi MiTV-MFTR0: frames of 50-70 ms), and the
    // glass of a film that had just stopped took the main thread for about 37 ms of a menu's
    // opening. A glass not baked yet is not drawn; until then the one before it stays.

    val density = LocalDensity.current
    var screen by remember { mutableStateOf(Size.Zero) }
    suspend fun baked(glass: ImageBitmap?): ImageBitmap? {
        // A film's plate is never the still glass (below): nothing to bake.
        if (glass == null || plate == null || screen == Size.Zero || filmPlate) return null
        val size = screen
        return withContext(Dispatchers.Default) {
            bakePlate(plateTinted(glass), size, plate, with(density) { corner.toPx() }, with(density) { 1.2.dp.toPx() })
        }
    }
    val top by produceState<ImageBitmap?>(null, shown, plate, screen, corner) { value = baked(shown) }
    val bottom by produceState<ImageBitmap?>(null, under, plate, screen, corner) { value = baked(under) }
    var filmTop by remember(corner) { mutableStateOf<ImageBitmap?>(null) }
    var filmBottom by remember(corner) { mutableStateOf<ImageBitmap?>(null) }
    var smoke by remember(corner) { mutableStateOf<ImageBitmap?>(null) }
    val filmSwap = remember { Animatable(1f) }
    LaunchedEffect(plate, screen, deepSmoke, corner) {
        if (plate == null || screen == Size.Zero) return@LaunchedEffect
        smoke = withContext(Dispatchers.Default) { bakePlate(smokeGlass(if (deepSmoke) FILM_SMOKE_ALONE else FILM_SMOKE), screen, plate, with(density) { corner.toPx() }, with(density) { 1.2.dp.toPx() }) }
    }
    LaunchedEffect(film, plate, screen, corner) {
        if (film == null || plate == null || screen == Size.Zero) {
            filmTop = null
            filmBottom = null
            return@LaunchedEffect
        }
        val baked = withContext(Dispatchers.Default) { bakePlate(plateTinted(film), screen, plate, with(density) { corner.toPx() }, 0f, edge = false) }
        // Not on screen: the new frame simply takes over.
        if (filmTop == null || cover() < 0.01f) {
            filmTop = baked
            filmBottom = null
            filmSwap.snapTo(1f)
            return@LaunchedEffect
        }
        filmBottom = filmTop.takeIf { filmSwap.value > 0.5f } ?: filmBottom
        filmTop = baked
        filmSwap.snapTo(0f)
        filmSwap.animateTo(1f, tween(FILM_SWAP_MS, easing = Motion.EaseOut))
        filmBottom = null
    }
    val frostPaint = remember { androidx.compose.ui.graphics.Paint() }

    Canvas(Modifier.fillMaxSize().onSizeChanged { screen = Size(it.width.toFloat(), it.height.toFloat()) }) {
        if (plate == null) return@Canvas
        // A film's plate stays the film's, moving or stopped: switched to the still glass as the
        // film stopped (a menu, Control Center, the grid), it turned from see-through to frosted
        // all over, another colour (the owner, Xiaomi MiTV-MFTR0).
        val alpha = if (filmPlate) 0f else visibility()
        // The film's plate, while the film shows and the plate over a picture does not hide it.
        // With no frame to frost (an input's picture, which cannot be copied) it is the smoke and
        // the lit edge alone, so the top row keeps a plate over anything.
        val base = (1f - smooth(((scroll() / collapse).coerceIn(0f, 1f) / 0.55f).coerceIn(0f, 1f))) * (1f - toSaver())
        val frame = filmTop
        val edge = smoke
        val filmOpacity = if (AerialSettings.plateStyle == 1) 0.78f else 1f
        if (!stillOverFilm && edge != null && (filmPlate || cover() > 0.01f) && alpha < 0.99f && base > 0.01f) {
            val p = (scroll() / collapse).coerceIn(0f, 1f)
            val r = plate.translate(0f, -scroll() - lift()).inflate(PlateSwell.toPx() * smooth((p / 0.55f).coerceIn(0f, 1f)))
            val t = filmSwap.value
            val under = filmBottom
            // The old frame whole under the new, both in one layer laid over the film at FILM_FROST.
            if (frame != null && t < 1f && under != null) {
                frostPaint.alpha = FILM_FROST * base * filmOpacity
                drawContext.canvas.saveLayer(r, frostPaint)
                drawBaked(under, r, 1f)
                drawBaked(frame, r, t)
                drawContext.canvas.restore()
            } else if (frame != null) {
                drawBaked(frame, r, FILM_FROST * base * filmOpacity)
            }
            drawBaked(edge, r, base * filmOpacity)
        }

        // The plate rides with its row and dissolves into the frosted background: it fades
        // over the first half of the scroll, swelling a little as if lifting off, and settles
        // back the same way when focus returns to the top row. Kept small on purpose: the
        // whole screen shrinking back into the plate read as too much.
        val p = (scroll() / collapse).coerceIn(0f, 1f)
        val rest = 1f - smooth((p / 0.55f).coerceIn(0f, 1f))
        if (alpha < 0.01f) return@Canvas
        val grow = PlateSwell.toPx() * (1f - rest)
        val r = plate.translate(0f, -scroll() - lift()).inflate(grow)
        val t = swap.value
        val opacity = if (AerialSettings.plateStyle == 1) 0.16f else PLATE_OPACITY
        val below = bottom.takeIf { under != null }
        if (t < 1f) below?.let { drawBaked(it, r, alpha * opacity) }
        top?.let { drawBaked(it, r, (if (below != null) alpha * t else alpha) * opacity) }
        if (AerialSettings.plateStyle == 1) {
            drawRoundRect(Color.White.copy(alpha = 0.19f * alpha), r.topLeft, r.size,
                CornerRadius(corner.toPx()), style = Stroke(width = 1.4.dp.toPx()))
        }

    }
}

/** A plate baked at its resting place, drawn stretched to [at]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBaked(image: ImageBitmap, at: Rect, alpha: Float) = drawImage(
    image,
    dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()),
    dstSize = IntSize(at.width.roundToInt(), at.height.roundToInt()),
    alpha = alpha,
    filterQuality = FilterQuality.Low,
)

private fun smooth(x: Float) = x * x * (3f - 2f * x)

/** The film plate's tint over the film and its frosted frame, as one pixel the plate stretches. */
private fun smokeGlass(color: Int): ImageBitmap =
    android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) }.asImageBitmap()

/** How much of the film plate is its frosted key frame; the rest is the film itself, moving. */
private const val FILM_FROST = 0.55f

/**
 * The film plate's smoke: a little black, so the tiles keep their contrast over a bright film.
 * Deeper since the film is not shaded (18% before): the shade had darkened the film under it too.
 */
private val FILM_SMOKE = android.graphics.Color.argb(72, 0, 0, 0)

/**
 * With no frosted frame under it (Wallpapers.filmGlassless): a milky white veil, not smoke. Black
 * (40%) made the plate a dark slab over the film, nothing like glass (the owner, TCL MT5879,
 * 2026-11-01). White lifts it as glass lit from within, as Tigris and CleanTV do with no blur; the
 * lit edge does the rest. The plate with a frosted frame (FILM_SMOKE) the owner keeps as it is.
 */
private val FILM_SMOKE_ALONE = android.graphics.Color.argb(38, 255, 255, 255)

/** A new key frame fades in over the last: slow, as the glass is soft, and seldom (GLASS_EVERY_MS). */
private const val FILM_SWAP_MS = 700

/** The Liquid Glass plate under the top row: how far it reaches past the tiles, and its corners. */
val PlatePadH = 26.dp
val PlatePadV = 20.dp
internal val PlateCorner = 42.dp

/** Panels' background (PanelBackdrop): the frosted picture under this much black. */
private const val GRID_SHADE = 0.55f
/** Let the wallpaper beneath the frosted plate read through the glass. */
private const val PLATE_OPACITY = 0.84f

/** How much the plate swells as it dissolves into the grid's background. */
private val PlateSwell = 14.dp

/** Tint the baked frost dark while retaining a little of the selected wallpaper's light. */
private val PlateTint = floatArrayOf(
    0.62f, 0f, 0f, 0f, 8f,
    0f, 0.62f, 0f, 0f, 8f,
    0f, 0f, 0.62f, 0f, 8f,
    0f, 0f, 0f, 1f, 0f,
)

/** The glass picture with the plate's tint applied ahead of time, so the plate is one plain draw. */
private fun plateTinted(src: ImageBitmap): ImageBitmap {
    val out = src.asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    val paint = android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(PlateTint) }
    android.graphics.Canvas(out).drawBitmap(src.asAndroidBitmap(), 0f, 0f, paint)
    return out.frozen().asImageBitmap()
}

/**
 * The part of [glass] (stretched over [screen]) under [plate], cut to the plate's outline, with its
 * lit edge: glass, continuous outline and lit edge baked into one picture at the plate's resting
 * place and size, stretched as it swells and riding up with its row as it fades. The GPU draws one
 * image. Composing them in shaders while drawing (1.27) came out solid white on older GPUs (Xiaomi
 * MiTV-ASTP0, Android 9, Mali-G31, issue #183; a HuiQu projector, #181) and drawn apart they cost
 * 3 ms more a frame than the plain rounded plate.
 */
private fun bakePlate(glass: ImageBitmap, screen: Size, plate: Rect, radius: Float, rim: Float, edge: Boolean = true): ImageBitmap {
    val w = plate.width.roundToInt().coerceAtLeast(1)
    val h = plate.height.roundToInt().coerceAtLeast(1)
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    canvas.drawBitmap(
        glass.asAndroidBitmap(),
        Matrix().apply { setScale(screen.width / glass.width, screen.height / glass.height); postTranslate(-plate.left, -plate.top) },
        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
    )
    canvas.drawBitmap(smoothMask(w, h, radius), 0f, 0f, android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
    if (edge) canvas.drawBitmap(glassEdge(w, h, radius, rim).asAndroidBitmap(), 0f, 0f, null)
    return out.frozen().asImageBitmap()
}

/**
 * What Home shows behind panels. Folders and Hidden Apps open on Home frosted, as on tvOS: the
 * grid's frosted background fading over it [frost] of the way, one full-screen draw of a small
 * picture (in "Follow App" mode, which has none, a dark veil). Control Center keeps Home sharp
 * under a dark [veil], its own panel the glass (1.41 frosted all of Home behind it too, which
 * owners took for everything gone blurry).
 */
@Composable
fun PanelBackdrop(frosted: ImageBitmap?, frost: () -> Float, veil: () -> Float) {
    val (shown, under, swap) = rememberFrostSwap(frosted)
    val dark = remember(shown) { shown?.let { darkened(it, GRID_SHADE) } }
    val darkUnder = remember(under) { under?.let { darkened(it, GRID_SHADE) } }
    Canvas(Modifier.fillMaxSize()) {
        val f = frost()
        if (f >= 0.01f) {
            val full = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val t = swap()
            if (dark == null) drawRect(Color.Black, alpha = 0.55f * f)
            else if (darkUnder != null && t < 1f) {
                drawImage(darkUnder, dstSize = full, filterQuality = FilterQuality.Low, alpha = f)
                drawImage(dark, dstSize = full, filterQuality = FilterQuality.Low, alpha = f * t)
            } else drawImage(dark, dstSize = full, filterQuality = FilterQuality.Low, alpha = f)
        }
        val v = veil()
        if (v >= 0.01f) drawRect(Color.Black, alpha = 0.45f * v)
    }
}

/** A small picture darkened ahead of time, so the grid's background costs no tint per frame. */
private fun darkened(src: ImageBitmap, alpha: Float): ImageBitmap {
    val out = src.asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    android.graphics.Canvas(out).drawColor(android.graphics.Color.argb((alpha * 255).roundToInt(), 0, 0, 0))
    return out.asImageBitmap()
}

/**
 * The large clock, as on the lock screen: the date (in Chinese, with the lunar one) over the time
 * in heavy digits, and under it the weather, the city it is for (issue #59) and today's high and
 * low. Left or right, the three lines share one edge, the tiles' edge. Each line's box is its
 * capitals' height ([capBox]), so the gaps between them are the gaps a reader sees. A soft shadow
 * keeps them readable on bright photos. The clock screensaver shows the same.
 */
@Composable
fun ShelfClock(
    now: LocalDateTime,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
    /** How far the time has moved to the screensaver's place ([toSaverClock]); the date and weather go. */
    toSaver: () -> Float = { 0f },
    /** The screensaver is up over Home, carrying this clock: it wanders as the screensaver's does. */
    saving: Boolean = false,
    /** The screensaver is carrying Home's wallpaper on: the date and weather go before the time moves. */
    away: Boolean = false,
) {
    val drift = heldDrift(saving, now)
    val shadow = Shadow(Color.Black.copy(alpha = 0.28f), Offset(0f, 2f), blurRadius = 18f)
    // The Chinese calendar's date and the weather's details in white too, only lighter in weight:
    // dimmed, they faded into an unshaded film (the owner, Xiaomi MiTV-MFTR0).
    val second = SpanStyle(fontWeight = FontWeight.W500)
    // Gone in the first 400 ms, while the time has barely set off (its 2 s ease-in-out). Fading
    // along its progress (1.52), they were still there as the time rose through the date, and over
    // a moving film, at 8-10 frames a second on Xiaomi MiTV-MFTR0, they read as cut away in steps.
    // Back on Home they return once the time is nearly in place (CLOCK_BACK_MS), as they went.
    val reduced = LocalReducedMotion.current
    val asideGone by animateFloatAsState(
        if (away) 1f else 0f,
        if (reduced) snap() else if (away) tween(400, easing = Motion.EaseOut) else tween(400, delayMillis = CLOCK_BACK_MS * 7 / 10, easing = Motion.EaseOut),
        label = "clock-aside",
    )
    val aside = Modifier.graphicsLayer {
        alpha = 1f - asideGone
        // No offscreen buffer: it would be the line's capBox, and while the line faded the Chinese,
        // the icon and the shadow above and below it were cut off, the whole line springing open
        // as the fade ended (the owner, Xiaomi MiTV-MFTR0).
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
    Column(modifier, horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        // On a TV set to Chinese, the Chinese calendar's date follows, as on the iPhone's lock screen.
        val lunar = if (Locale.getDefault().language == "zh") Lunar.text(now.toLocalDate()) else null
        BasicText(
            buildAnnotatedString {
                append(dateText(now))
                if (lunar != null) withStyle(second) { append("  $lunar") }
            },
            style = Type.ClockDate.copy(shadow = shadow),
            modifier = aside.capBox(Type.ClockDate.fontSize),
        )
        val context = LocalContext.current
        val softDigits = remember { DiagLog.softClock(context) }
        var timeLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
        BasicText(
            timeText(now),
            style = Type.Clock.copy(shadow = shadow),
            modifier = Modifier.padding(top = 16.dp)
                .toSaverClock(toSaver, Type.Clock.fontSize, 0.dp, drift)
                .capBox(Type.Clock.fontSize)
                .then(if (softDigits) Modifier.softwareText({ timeLayout }, toSaver) else Modifier),
            onTextLayout = { timeLayout = it },
        )
        Weather.now?.takeIf { AerialSettings.showWeather }?.let { w ->
            val place = Weather.place?.takeIf { it.length <= 12 }
            val range = if (w.high != null && w.low != null) stringResource(R.string.weather_high_low, w.high, w.low) else null
            val detail = listOfNotNull(place, stringResource(conditionName(w.kind)), range).joinToString(" · ")
            Row(aside.padding(top = 18.dp).capBox(Type.ClockDetail.fontSize), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(glyphFor(w), Color.White, 18.dp, Modifier.padding(end = 7.dp))
                BasicText(
                    buildAnnotatedString {
                        append(stringResource(R.string.weather_temperature, w.celsius))
                        withStyle(second) { append("  $detail") }
                    },
                    style = Type.ClockDetail.copy(shadow = shadow),
                )
            }
        }
    }
}

/**
 * How far the clock has wandered with the screensaver ([saverDrift]), held once it ends: the time
 * goes back from where it was, the wander shrinking with the rest of the way ([toSaverClock]).
 * Dropped at once on waking, the time jumped up to 24 dp in the first frame of its way back.
 */
@Composable
private fun heldDrift(saving: Boolean, now: LocalDateTime): DpOffset {
    var held by remember { mutableStateOf(DpOffset.Zero) }
    if (saving) held = saverDrift(now)
    return held
}

/** Inter's cap top below the top of a line of natural height, as a share of the font size. */
private const val CAP_TOP = 0.242f

/** Inter's cap height (and its digits' height), as a share of the font size. */
private const val CAP_HEIGHT = 0.727f

/**
 * Carries Home's time to where the screensaver shows it, top right and at its size, as [progress]
 * goes from 0 to 1: when the screensaver carries on the aerial wallpaper's film, Home's clock
 * becomes the screensaver's rather than one fading out and another in. [fontSize] is the time's
 * size on Home and [capTop] where its digits' cap top lies in this element's box.
 */
private fun Modifier.toSaverClock(progress: () -> Float, fontSize: TextUnit, capTop: Dp, drift: DpOffset = DpOffset.Zero): Modifier = composed {
    // Where Home lays the time out, read before this element's own transform.
    var placed by remember { mutableStateOf<Pair<Rect, Float>?>(null) }
    onGloballyPositioned { placed = it.boundsInRoot() to it.findRootCoordinates().size.width.toFloat() }
        .graphicsLayer {
            val p = progress()
            val (box, rootW) = placed ?: return@graphicsLayer
            if (p <= 0f) return@graphicsLayer
            val s = SaverClockStyle.fontSize.toPx() / fontSize.toPx()
            val k = 1f + (s - 1f) * p
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = k
            scaleY = k
            val targetCapTop = SaverClockTop.toPx() + SaverClockStyle.fontSize.toPx() * CAP_TOP
            val targetLeft = if (AerialSettings.clockRight) rootW - SaverClockSide.toPx() - box.width * s else SaverClockSide.toPx()
            translationX = p * (targetLeft - box.left + drift.x.toPx())
            translationY = p * (targetCapTop - s * capTop.toPx() - box.top + drift.y.toPx())
            // The screensaver shows no time: Home's goes as the screensaver comes.
            if (!AerialSettings.screensaverClock) alpha = 1f - p
            // Its shadow lies outside the capBox: an offscreen buffer would cut it as it fades.
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
}

/**
 * Draws a line of text from a picture made on the CPU, while [moving] is 0: the GPU's own way with
 * glyphs this large left the big clock's slopes and curves jagged on ZTE W152D (Amlogic S905L4,
 * Mali-450, OpenGL ES 2), where drawing Home in software (soft_layer) made them smooth (issue
 * #1658). Only where [DiagLog.softClock] says so. While the time moves to the screensaver's place,
 * scaled down, the text is drawn as usual: a picture shrunk to a third would shimmer.
 */
private fun Modifier.softwareText(layout: () -> TextLayoutResult?, moving: () -> Float) = drawWithCache {
    val text = layout()
    val shadow = text?.layoutInput?.style?.shadow
    // Room for the shadow, which lies outside the text's box.
    val pad = shadow?.let { ceil(it.blurRadius + maxOf(abs(it.offset.x), abs(it.offset.y))).toInt() + 2 } ?: 0
    val w = text?.let { ceil(it.size.width.toFloat()).toInt() + 2 * pad } ?: 0
    val h = text?.let { ceil(it.size.height.toFloat()).toInt() + 2 * pad } ?: 0
    val picture = if (text != null && w > 0 && h > 0) {
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
            translate(pad.toFloat(), pad.toFloat()) { drawText(text) }
        }
        bitmap
    } else null
    onDrawWithContent {
        if (picture == null || moving() > 0f) drawContent()
        else drawImage(picture, Offset(-pad.toFloat(), -pad.toFloat()))
    }
}

/**
 * Lays a line of text out as just its capitals' height, from their top to the baseline, drawn where
 * it was: so a line's box is the ink a reader sees, and lines line up by their tops and baselines.
 * Descenders and accents hang outside the box.
 */
private fun Modifier.capBox(fontSize: TextUnit) = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val baseline = p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height
    val top = (baseline - fontSize.toPx() * CAP_HEIGHT).roundToInt().coerceAtLeast(0)
    layout(p.width, baseline - top) { p.place(0, -top) }
}

private fun conditionName(kind: WeatherKind): Int = when (kind) {
    WeatherKind.Clear -> R.string.weather_clear
    WeatherKind.PartlyCloudy -> R.string.weather_partly_cloudy
    WeatherKind.Cloudy -> R.string.weather_cloudy
    WeatherKind.Fog -> R.string.weather_fog
    WeatherKind.Rain -> R.string.weather_rain
    WeatherKind.Snow -> R.string.weather_snow
    WeatherKind.Thunder -> R.string.weather_thunder
}

private fun clockWeight(normal: FontWeight): FontWeight = if (AerialSettings.clockSizeMode == 2) FontWeight.Bold else normal

private fun clockInk(): Color = when (AerialSettings.clockTextColor) { 1 -> Color(0xFF252A30); 2 -> Color.Black; else -> Color.White }

/** The desktop header shares one line order for all three alignments. */
@Composable
internal fun CleanStyleClock(
    now: LocalDateTime,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
    scale: Float = 1f,
    toSaver: () -> Float = { 0f },
    islandBounds: IslandClockBounds? = null,
) {
    fun track(part: IslandClockPart) = islandBounds?.run { Modifier.trackIslandClock(part) } ?: Modifier
    val shadow = if (AerialSettings.clockTextColor == 0) Shadow(Color.Black.copy(alpha = 0.34f), Offset(0f, 2f), blurRadius = 12f) else null
    val aside = Modifier.graphicsLayer {
        alpha = 1f - (toSaver() * 2.5f).coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
    val greeting = when (now.hour) {
        in 5..11 -> R.string.home_good_morning
        in 12..16 -> R.string.home_good_afternoon
        in 17..21 -> R.string.home_good_evening
        else -> R.string.home_good_night
    }
    val context = LocalContext.current
    val softDigits = remember { DiagLog.softClock(context) }
    var timeLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Column(modifier, horizontalAlignment = alignment) {
        if (AerialSettings.showHomeGreeting) BasicText(
            stringResource(greeting),
            style = Type.Body.copy(
                fontFamily = OutfitMedium, fontWeight = clockWeight(FontWeight.W500),
                fontSize = 13.sp * scale, letterSpacing = 0.22.em,
                color = clockInk().copy(alpha = 0.78f), shadow = shadow,
            ),
            modifier = aside.then(track(IslandClockPart.Greeting)),
        )
        if (AerialSettings.showHomeTime) BasicText(
            timeText(now),
            style = Type.Clock.copy(
                fontFamily = OutfitLight, fontWeight = clockWeight(FontWeight.W300),
                fontSize = 54.sp * scale, lineHeight = 59.sp * scale, letterSpacing = (-0.04).em,
                color = clockInk(), shadow = shadow,
            ),
            modifier = Modifier.toSaverClock(toSaver, 54.sp * scale, 13.dp * scale)
                .then(track(IslandClockPart.Time))
                .then(if (softDigits) Modifier.softwareText({ timeLayout }, toSaver) else Modifier),
            onTextLayout = { if (softDigits) timeLayout = it },
        )
        if (AerialSettings.showHomeDate) {
            val date = now.toLocalDate()
            val lunar = if (AerialSettings.showLunarDate) remember(date) { Lunar.text(date) } else null
            val civilDate = dateText(now)
            val dateLine = if (lunar == null) civilDate else
                "$civilDate · ${stringResource(R.string.lunar_date_value, lunar)}"
            BasicText(
                dateLine,
                style = Type.Caption.copy(
                    fontFamily = OutfitRegular, fontWeight = clockWeight(FontWeight.W400),
                    fontSize = 14.sp * scale, color = clockInk().copy(alpha = 0.88f), shadow = shadow,
                ),
                modifier = aside.padding(top = 4.dp * scale).then(track(IslandClockPart.Date)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Weather.now?.takeIf { AerialSettings.showWeather }?.let { w ->
            Row(aside.padding(top = 8.dp * scale).then(track(IslandClockPart.Weather)), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(glyphFor(w), clockInk(), 24.dp * scale, Modifier.padding(end = 6.dp * scale))
                val city = Weather.place?.takeIf { it.isNotBlank() }
                WeatherReading(w, city, Type.Title.copy(
                    fontFamily = OutfitRegular, fontWeight = clockWeight(FontWeight.W500),
                    fontSize = 17.sp * scale, color = clockInk().copy(alpha = 0.92f), shadow = shadow,
                ), scale)
            }
        }
        DeviceCapacity(aside.padding(top = 6.dp * scale).then(track(IslandClockPart.Capacity)), shadow, scale)
    }
}

/** Poll only while Home is resumed; no background memory polling during video playback. */
@Composable
private fun DeviceCapacity(modifier: Modifier = Modifier, shadow: Shadow? = null, scale: Float = 1f) {
    if (!AerialSettings.showDeviceCapacity) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val values by produceState<Pair<Long, Long>?>(null, context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
                        memory.availMem to StatFs(Environment.getDataDirectory().path).availableBytes
                    }.getOrNull()
                }
                delay(30_000)
            }
        }
    }
    values?.let { (memory, storage) ->
        BasicText(
            stringResource(R.string.home_device_capacity, Formatter.formatShortFileSize(context, memory), Formatter.formatShortFileSize(context, storage)),
            style = Type.Caption.copy(fontWeight = clockWeight(FontWeight.W400), fontSize = 12.sp * scale, color = clockInk().copy(alpha = 0.85f), shadow = shadow),
            modifier = modifier,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The compact time, date and weather on the same centerline as the corner Settings button.
 */
@Composable
fun CornerClock(now: LocalDateTime, modifier: Modifier = Modifier, toSaver: () -> Float = { 0f }, saving: Boolean = false, showDate: Boolean = false, showCapacity: Boolean = true, scale: Float = 1f) {
    val drift = heldDrift(saving, now)
    val dim = clockInk().copy(alpha = 0.92f)
    val shadow = if (AerialSettings.clockTextColor == 0) Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 8f) else null
    val timeSize = (Type.Title.fontSize.value * scale).coerceAtMost(22f).sp
    Column(modifier) {
        if (AerialSettings.showHomeTime || showDate && AerialSettings.showHomeDate || AerialSettings.showWeather && Weather.now != null) Row(Modifier.height(HomeSettingsFocusSize), verticalAlignment = Alignment.CenterVertically) {
            if (AerialSettings.showHomeTime) BasicText(
                timeText(now), style = Type.SmallClock.copy(fontWeight = clockWeight(FontWeight.W400), fontSize = timeSize, color = dim, shadow = shadow),
                modifier = Modifier.toSaverClock(toSaver, timeSize, timeSize.value.dp * CAP_TOP, drift),
            )
            if (showDate && AerialSettings.showHomeDate) BasicText(dateText(now), style = Type.Caption.copy(fontWeight = clockWeight(FontWeight.W400), fontSize = Type.Caption.fontSize * scale, color = dim, shadow = shadow), modifier = Modifier.padding(start = if (AerialSettings.showHomeTime) 8.dp * scale else 0.dp))
            if (showDate && AerialSettings.showHomeDate && AerialSettings.showLunarDate) {
                val date = now.toLocalDate()
                val lunar = remember(date) { Lunar.text(date) }
                if (lunar != null) BasicText(stringResource(R.string.lunar_date_value, lunar),
                    style = Type.Caption.copy(fontWeight = clockWeight(FontWeight.W400), fontSize = Type.Caption.fontSize * scale, color = dim, shadow = shadow),
                    modifier = Modifier.padding(start = 8.dp * scale).graphicsLayer {
                        alpha = 1f - (toSaver() * 2.5f).coerceIn(0f, 1f)
                    })
            }
            Weather.now?.takeIf { AerialSettings.showWeather }?.let { w ->
                val aside = Modifier.graphicsLayer {
                    alpha = 1f - (toSaver() * 2.5f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                GlyphIcon(glyphFor(w), dim, 18.dp * scale, aside.padding(start = if (AerialSettings.showHomeTime || showDate && AerialSettings.showHomeDate) 16.dp * scale else 0.dp, end = 6.dp * scale))
                val place = Weather.place?.takeIf { it.length <= 12 }
                WeatherReading(w, place, Type.Headline.copy(
                    fontWeight = clockWeight(FontWeight.W500), fontSize = Type.Headline.fontSize * scale, color = dim, shadow = shadow,
                ), scale, aside)
            }
        }
        if (showCapacity) DeviceCapacity(Modifier.graphicsLayer { alpha = 1f - (toSaver() * 2.5f).coerceIn(0f, 1f) }, shadow, scale)
    }
}

@Composable
private fun WeatherReading(
    weather: WeatherNow, city: String?, style: TextStyle, scale: Float, modifier: Modifier = Modifier,
) {
    val range = if (weather.high != null && weather.low != null)
        stringResource(R.string.weather_high_low, weather.high, weather.low) else null
    val current = stringResource(R.string.weather_current_temperature, weather.celsius)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(9.dp * scale), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            listOfNotNull(city, current).joinToString("  "),
            style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (range != null) BasicText(
            "·  $range",
            style = style.copy(fontSize = style.fontSize * 0.8f, fontWeight = FontWeight.W400,
                color = style.color.copy(alpha = style.color.alpha * 0.74f)),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

private fun glyphFor(w: WeatherNow): Glyph = when (w.kind) {
    WeatherKind.Clear -> if (w.day) Glyph.Sun else Glyph.Moon
    WeatherKind.PartlyCloudy -> if (w.day) Glyph.CloudSun else Glyph.Cloud
    WeatherKind.Cloudy -> Glyph.Cloud
    WeatherKind.Fog -> Glyph.CloudFog
    WeatherKind.Rain -> Glyph.CloudRain
    WeatherKind.Snow -> Glyph.CloudSnow
    WeatherKind.Thunder -> Glyph.CloudBolt
}

/** "VPN" in a thin frame beside the network glyph while a VPN is up, as iOS's status bar has it (issue #809). */
@Composable
fun VpnBadge(color: Color, modifier: Modifier = Modifier, fontSize: TextUnit = 10.sp) {
    BasicText(
        stringResource(R.string.net_vpn),
        style = Type.Caption.copy(color = color, fontSize = fontSize, fontWeight = FontWeight.W700, letterSpacing = 0.04.em),
        modifier = modifier
            .smoothBorder(1.2.dp, color, 4.dp)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

internal val HomeSettingsButtonWidth = 49.dp
internal val HomeSettingsButtonHeight = 40.dp
internal val HomeSettingsFocusSize = 28.dp

internal val HomeShortcutStep = 40.dp

/** Keep the gear at the end and use the same focus and idle treatment for every action. */
@Composable
internal fun StatusPills(
    shortcuts: List<DesktopShortcut>,
    network: NetworkStatus,
    enabled: Boolean,
    requesterFor: (DesktopShortcut?) -> FocusRequester,
    onFocusWithin: (Boolean) -> Unit,
    onButtonFocused: (DesktopShortcut?) -> Unit,
    onClick: (DesktopShortcut?) -> Unit,
    modifier: Modifier = Modifier,
    pointerEnabled: Boolean = true,
    upTarget: () -> FocusRequester = { FocusRequester.Default },
    downTarget: () -> FocusRequester = { FocusRequester.Default },
) {
    val buttons = remember(shortcuts) { shortcuts + listOf<DesktopShortcut?>(null) }
    Row(
        modifier.height(HomeSettingsButtonHeight).onFocusChanged { onFocusWithin(it.hasFocus) }
            .focusGroup().padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        buttons.forEachIndexed { index, shortcut ->
            key(shortcut) {
                val glyph = when (shortcut) {
                    DesktopShortcut.Source -> Glyph.Input
                    DesktopShortcut.Network -> when (network.kind) {
                        NetKind.Wifi -> Glyph.Wifi
                        NetKind.Ethernet -> Glyph.Ethernet
                        NetKind.Offline -> Glyph.Offline
                    }
                    DesktopShortcut.Clean -> Glyph.Trash
                    DesktopShortcut.Power -> Glyph.Power
                    DesktopShortcut.Wallpaper -> Glyph.Photo
                    null -> Glyph.Gear
                }
                Pressable(
                    onClick = { onClick(shortcut) },
                    enabled = enabled,
                    pointerEnabled = pointerEnabled,
                    focusRequester = requesterFor(shortcut),
                    focusedScale = 1f,
                    label = stringResource(shortcut?.label ?: R.string.cc_settings),
                    modifier = Modifier.width(HomeShortcutStep - 1.dp).height(34.dp)
                        .onFocusChanged { if (it.isFocused) onButtonFocused(shortcut) }
                        .focusProperties {
                            left = if (index > 0) requesterFor(buttons[index - 1]) else FocusRequester.Cancel
                            right = if (index < buttons.lastIndex) requesterFor(buttons[index + 1]) else FocusRequester.Cancel
                            up = upTarget()
                            down = downTarget()
                        },
                ) { state ->
                    val background by animateColorAsState(
                        if (state.focused) Color.White.copy(alpha = 0.92f) else Color.Transparent,
                        tween(150, easing = Motion.EaseOut), label = "header-action-focus",
                    )
                    Box(Modifier.align(Alignment.Center).size(HomeSettingsFocusSize).clip(CircleShape).background(background),
                        contentAlignment = Alignment.Center) {
                        GlyphIcon(glyph, if (state.focused) Color(0xFF17202D) else Color.White.copy(alpha = 0.94f),
                            18.dp, level = network.level)
                    }
                }
            }
        }
    }
}

/** Rounded line symbols drawn locally: landscape, connection, and adjustment sliders. */
@Composable
private fun CapsuleGlyph(index: Int, color: Color, network: NetworkStatus) {
    Canvas(Modifier.size(23.dp)) {
        val stroke = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(color, Offset(x1, y1), Offset(x2, y2), strokeWidth = 1.7f, cap = StrokeCap.Round)
            when (index) {
                0 -> {
                    drawRoundRect(color, Offset(2f, 3f), Size(20f, 17f), CornerRadius(3f), style = stroke)
                    drawCircle(color, 1.6f, Offset(16.5f, 7.5f), style = stroke)
                    drawPath(Path().apply { moveTo(3f, 17f); lineTo(8f, 11f); lineTo(13f, 16f); lineTo(16f, 13f); lineTo(21f, 18f) }, color, style = stroke)
                }
                1 -> if (network.kind == NetKind.Ethernet) {
                    drawRoundRect(color, Offset(8f, 2f), Size(8f, 6f), CornerRadius(1.5f), style = stroke)
                    line(12f, 8f, 12f, 13f); line(5f, 13f, 19f, 13f)
                    line(5f, 13f, 5f, 17f); line(19f, 13f, 19f, 17f)
                    drawRoundRect(color, Offset(2f, 17f), Size(6f, 5f), CornerRadius(1.5f), style = stroke)
                    drawRoundRect(color, Offset(16f, 17f), Size(6f, 5f), CornerRadius(1.5f), style = stroke)
                } else {
                    drawArc(color, 220f, 100f, false, Offset(0f, 3f), Size(24f, 22f), style = stroke)
                    drawArc(color, 220f, 100f, false, Offset(4f, 8f), Size(16f, 15f), style = stroke)
                    drawArc(color, 220f, 100f, false, Offset(8f, 13f), Size(8f, 8f), style = stroke)
                    drawCircle(color, 1.5f, Offset(12f, 21f))
                    if (network.kind == NetKind.Offline) line(3f, 3f, 21f, 21f)
                }
                else -> {
                    line(3f, 7f, 7f, 7f); line(13f, 7f, 21f, 7f)
                    drawCircle(color, 3f, Offset(10f, 7f), style = stroke)
                    line(3f, 17f, 11f, 17f); line(17f, 17f, 21f, 17f)
                    drawCircle(color, 3f, Offset(14f, 17f), style = stroke)
                }
            }
        }
    }
}

@Composable
private fun StatusLabel(text: String, color: Color, maxWidth: Dp = 160.dp) {
    BasicText(
        text,
        style = Type.Caption.copy(
            fontFamily = OutfitMedium, fontWeight = FontWeight.W500,
            fontSize = 14.sp, letterSpacing = 0.01.em, color = color,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = maxWidth),
    )
}
