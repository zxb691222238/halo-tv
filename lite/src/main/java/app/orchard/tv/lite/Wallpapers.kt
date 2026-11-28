package app.orchard.tv.lite

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class WallpaperKind { Daily, Builtin, Photo, Online }

class Wallpaper(val id: String, val kind: WallpaperKind, val title: String, val caption: String? = null)

/** The full app's screensaver kinds that Lite has (no system screensaver: Lite is no DreamService). */
enum class ScreensaverMode(val key: String) {
    Photos("photos"), OnlinePictures("bing_online"), FlipClock("flip_clock"), Videos("videos");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: FlipClock
    }
}

/**
 * What is behind Home, as the full app's wallpaper/Wallpapers.kt with its ids, so the phone page
 * works the same: Bing's photo of the day ("daily:latest" follows the newest; the last eight are
 * kept), Aerial's built-in pictures ("grad:<key>"), the owner's photos from the phone
 * ("photo:<id>"; "photos:rotate" shows a different one each day). Lite has no moving wallpapers.
 *
 * Home's backdrop is baked once per picture at the screen's size, shaded, kept on disk; its frosted
 * copy makes the glass. Main thread for state; [load] and the fetches run on a background thread.
 */
object Wallpapers {
    private const val TAG = "AerialLite"
    const val LATEST_DAILY = "daily:latest"
    const val ROTATE_PHOTOS = "photos:rotate"
    private const val ONLINE = "online:bing"
    const val VIDEOS = "videos:mine"
    private const val FOLLOW = "follow"
    private const val FALLBACK = "hills_dusk"

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var dailyDir: File
    private lateinit var photoDir: File
    private val onlineRequests = OnlineWallpaperRequests()
    private var selectionGeneration = 0L
    @Volatile private var pictureVersion = 0L

    @Volatile var selectedId = LATEST_DAILY; private set
    @Volatile var items: List<Wallpaper> = emptyList(); private set
    /** Null: the screensaver follows the wallpaper. */
    private var chosenScreensaver: ScreensaverMode? = null

    val screensaverFollows: Boolean get() = chosenScreensaver == null

    /** The full app's rule: a picture wallpaper's screensaver is its photos; Lite has no wallpaper film. */
    val screensaver: ScreensaverMode get() = chosenScreensaver ?: ScreensaverMode.FlipClock

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("wallpaper", Context.MODE_PRIVATE)
        dailyDir = File(app.filesDir, "daily").apply { mkdirs() }
        photoDir = File(app.filesDir, "photos").apply { mkdirs() }
        selectedId = prefs.getString("selected", LATEST_DAILY) ?: LATEST_DAILY
        val savedSaver = prefs.getString("screensaver", null)
        chosenScreensaver = savedSaver?.takeUnless { it == FOLLOW }?.let(ScreensaverMode::of)
        if (savedSaver == "clock" || savedSaver == "aerial") {
            prefs.edit().putString("screensaver", ScreensaverMode.FlipClock.key).apply()
        }
        rebuildList()
    }

    fun select(id: String) {
        selectionGeneration++
        selectedId = id
        prefs.edit().putString("selected", id).apply {
            if (id == LATEST_DAILY) { remove("daily_override"); remove("daily_anchor") }
        }.apply()
    }

    /** Manual next on the desktop. Group selections stay groups so their next scheduled turn still occurs. */
    fun shuffle(): Boolean {
        val pool = items
        val current = resolve()?.id ?: "grad:$FALLBACK"
        if (selectedId == ROTATE_PHOTOS) {
            val photos = pool.filter { it.kind == WallpaperKind.Photo }
            if (photos.size < 2) return false
            val offset = prefs.getInt("photo_shuffle_offset", 0)
            val next = (offset.toLong() + kotlin.random.Random.nextInt(1, photos.size)) % photos.size
            prefs.edit().putInt("photo_shuffle_offset", next.toInt()).apply()
            selectionGeneration++
            return true
        }
        val kind = if (selectedId == LATEST_DAILY) WallpaperKind.Daily else resolve()?.kind
        val alternatives = pool.filter { it.id != current }
        val next = alternatives.filter { it.kind == kind }.randomOrNull()
            ?: alternatives.randomOrNull() ?: return false
        if (selectedId == LATEST_DAILY) {
            val latest = pool.firstOrNull { it.kind == WallpaperKind.Daily }
            prefs.edit().putString("daily_anchor", latest?.id.orEmpty()).putString("daily_override", next.id).apply()
            selectionGeneration++
        } else select(next.id)
        return true
    }

    fun chooseScreensaver(mode: ScreensaverMode) {
        chosenScreensaver = mode
        prefs.edit().putString("screensaver", mode.key).apply()
    }

    /** The concrete wallpaper the selection points at today. */
    fun resolve(id: String = selectedId): Wallpaper? = when (id) {
        LATEST_DAILY -> items.firstOrNull { it.kind == WallpaperKind.Daily }.let { latest ->
            val pick = prefs.getString("daily_override", null)
            if (pick != null && prefs.getString("daily_anchor", null) == latest?.id.orEmpty())
                items.firstOrNull { it.id == pick } ?: latest else latest
        }
        ROTATE_PHOTOS -> items.filter { it.kind == WallpaperKind.Photo }.sortedBy { it.id }.let { photos ->
            if (photos.isEmpty()) resolve(LATEST_DAILY) else photos[((photoSlot() + prefs.getInt("photo_shuffle_offset", 0)) % photos.size).toInt()]
        }
        else -> items.firstOrNull { it.id == id }
    }

    /** Which turn "My Photos, in turn" is on: the local day, or the count of the chosen minutes (#1314). */
    private fun photoSlot(): Long {
        val now = System.currentTimeMillis()
        return (now + TimeZone.getDefault().getOffset(now)) / 60_000L / LiteSettings.photoMinutes.coerceAtLeast(1)
    }

    /** The turn the backdrop was last baked for, as [photoSlot]. */
    private var bakedSlot = Long.MIN_VALUE

    /** Whether "My Photos, in turn" is due for its next photo; notes the turn as baked when so. */
    fun rotationDue(): Boolean {
        if (selectedId != ROTATE_PHOTOS) return false
        val slot = photoSlot()
        if (slot == bakedSlot) return false
        bakedSlot = slot
        return true
    }

    /** The key the baked backdrop is kept under: the picture, and its file's age. */
    private fun bakeKey(wp: Wallpaper?): String {
        if (wp == null) return "grad:$FALLBACK"
        val revision = if (wp.id == ONLINE) "@${prefs.getLong("online_revision", 0)}" else ""
        return wp.id + "@" + (fileFor(wp)?.lastModified() ?: 0) + revision
    }

    fun rebuildList() {
        val zh = Locale.getDefault().language == "zh"
        val daily = readDailyIndex().map { Wallpaper("daily:${it.first}", WallpaperKind.Daily, it.second, it.third) }
        val builtins = Gradients.presets.map { Wallpaper("grad:${it.key}", WallpaperKind.Builtin, if (zh) it.nameZh else it.nameEn) }
        val photos = (photoDir.listFiles { f -> f.name.endsWith(".jpg") } ?: emptyArray())
            .sortedByDescending { it.lastModified() }
            .map { Wallpaper("photo:${it.name.removeSuffix(".jpg")}", WallpaperKind.Photo, if (zh) "我的照片" else "My Photo") }
        val online = if (onlineFile().isFile) listOf(Wallpaper(ONLINE, WallpaperKind.Online, app.getString(R.string.lite_bing_title))) else emptyList()
        items = daily + builtins + photos + online
    }

    private fun fileFor(w: Wallpaper): File? = when (w.kind) {
        WallpaperKind.Daily -> File(dailyDir, w.id.removePrefix("daily:") + ".jpg")
        WallpaperKind.Online -> onlineFile()
        WallpaperKind.Photo -> File(photoDir, w.id.removePrefix("photo:") + ".jpg")
        else -> null
    }

    /** The full picture at [w]×[h], unshaded. Off the main thread. */
    fun picture(wp: Wallpaper, w: Int, h: Int, whole: Boolean = false): Bitmap? = when (wp.kind) {
        WallpaperKind.Builtin -> Gradients.byKey(wp.id.removePrefix("grad:"))?.let { Gradients.render(it, w, h) }
        else -> fileFor(wp)?.takeIf { it.exists() }?.let { Images.decodeCover(it, w, h, whole = whole && wp.kind == WallpaperKind.Photo) }
    }

    private fun onlineFile() = File(app.filesDir, "bing-current.jpg")

    /** Bounded decode; the preview and the wallpaper share a single staged image. */
    fun onlinePicture(bytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val size = maxOf(options.outWidth, options.outHeight)
        if (size <= 0) return null
        var sample = 1
        while (size / sample > 1920) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }

    internal fun beginOnlineRequest() = onlineRequests.begin(selectedId, selectionGeneration)!!
    internal fun finishOnlineRequest(request: OnlineWallpaperRequests.Ticket) = onlineRequests.finish(request)
    internal fun contentRevision(id: String = selectedId): Long =
        if (id == ONLINE) prefs.getLong("online_revision", 0) else 0

    /** Encode off the UI thread, keeping the currently valid file untouched until commit. */
    internal fun prepareOnline(bitmap: Bitmap): File {
        // One replaceable private cache; never add online imagery to the upload library.
        val target = onlineFile()
        val temp = File.createTempFile("bing-", ".part", target.parentFile)
        try {
            check(!Thread.currentThread().isInterrupted)
            check(FileOutputStream(temp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) })
            check(!Thread.currentThread().isInterrupted)
            return temp
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    /** Main-thread validation and publication cannot interleave with another selection. */
    internal fun commitOnline(temp: File, request: OnlineWallpaperRequests.Ticket): String? {
        if (!onlineRequests.accepts(request, selectedId, selectionGeneration)) return null
        if (!temp.renameTo(onlineFile())) return null
        pictureVersion++
        synchronized(thumbs) { thumbs.remove(ONLINE) }
        prefs.edit().remove("baked").putLong("online_revision", prefs.getLong("online_revision", 0) + 1).apply()
        rebuildList()
        select(ONLINE)
        return ONLINE
    }

    private val thumbs = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 12
    }

    /** Groups keep their selection ID while their visible photo changes. */
    internal fun previewKey(id: String): String {
        val picture = resolve(id)?.id ?: return id
        return if (picture == ONLINE) "${picture}@${contentRevision(picture)}" else picture
    }

    /** A 384×216 thumbnail, for Personalize and the phone page. Off the main thread. */
    fun thumbnail(id: String): Bitmap? {
        val revision = pictureVersion
        val wp = resolve(id) ?: return null
        synchronized(thumbs) { thumbs[wp.id] }?.let { return it }
        val b = picture(wp, 384, 216) ?: return null
        synchronized(thumbs) { if (revision == pictureVersion) thumbs[wp.id] = b }
        return b
    }

    /** Use the existing online wallpaper cache, independently from the local photo selection. */
    fun onlineSaverPictures(): List<Wallpaper> = items
        .filter { it.kind == WallpaperKind.Daily || it.kind == WallpaperKind.Online }
        .ifEmpty { items.filter { it.kind == WallpaperKind.Builtin } }
        .shuffled()

    /** The photo screensaver's pictures: the owner's photos when there are any, else the daily ones, else the built-ins (issue #27). */
    fun saverPictures(): List<Wallpaper> {
        val photos = items.filter { it.kind == WallpaperKind.Photo }.ifEmpty { items.filter { it.kind == WallpaperKind.Daily } }
        return LocalSaverSelection.filter(app, false, photos.ifEmpty { items.filter { it.kind == WallpaperKind.Builtin } }) { it.id }.shuffled()
    }

    // ---- the backdrop ----

    /** Home's backdrop, shaded and baked at the screen's size, and the same picture frosted (before the shading) for the glass. */
    class Backdrop(val home: Bitmap, val frost: Bitmap)

    private fun homeFile() = File(app.filesDir, "backdrop.png")
    private fun frostFile() = File(app.filesDir, "frost.png")

    /** The backdrop of the current choice. Off the main thread. */
    fun load(): Backdrop {
        bakedSlot = photoSlot()
        // A second manual switch can arrive mid-bake. Key and pixels must refer to the same picture.
        val wallpaper = resolve()
        val key = bakeKey(wallpaper) + "@${Ui.screenW}x${Ui.screenH}"
        val f = homeFile()
        val ff = frostFile()
        if (prefs.getString("baked", null) == key && f.exists() && ff.exists()) {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
                @Suppress("DEPRECATION")
                inDither = true
            }
            val home = BitmapFactory.decodeFile(f.path, opts)
            val frost = BitmapFactory.decodeFile(ff.path)
            if (home != null && frost != null) return Backdrop(home, frost)
        }
        val full = wallpaper?.let { picture(it, Ui.screenW, Ui.screenH) }
            ?: Gradients.render(Gradients.byKey(FALLBACK)!!, Ui.screenW, Ui.screenH)
        val frost = Images.frost(full)
        Images.shadeForHome(full)
        runCatching {
            val tmp = File(f.path + ".part")
            FileOutputStream(tmp).use { full.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val ftmp = File(ff.path + ".part")
            FileOutputStream(ftmp).use { frost.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (tmp.renameTo(f) && ftmp.renameTo(ff)) prefs.edit().putString("baked", key).apply()
        }
        val small = full.copy(Bitmap.Config.RGB_565, false)
        full.recycle()
        return Backdrop(small, frost)
    }

    // ---- daily photos ----

    private fun readDailyIndex(): List<Triple<String, String, String>> = runCatching {
        val arr = JSONArray(File(dailyDir, "index.json").readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Triple(o.getString("date"), o.getString("title"), o.getString("caption"))
        }.filter { File(dailyDir, it.first + ".jpg").exists() }
    }.getOrDefault(emptyList())

    /**
     * Whether the newest photo on hand is still the current one. Bing's `startdate` is not China's
     * day: the photo up from 00:00 on the 20th is dated the 19th, its `fullstartdate` 202611191600
     * being UTC (the full app's issue #1630), so today's never seemed to be there. The next one is
     * due a day after the newest one's start; an index from before has no start and is fetched.
     */
    fun hasTodaysDaily(): Boolean = runCatching {
        val arr = JSONArray(File(dailyDir, "index.json").readText())
        val fmt = SimpleDateFormat("yyyyMMddHHmm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }
        val newest = (0 until arr.length()).mapNotNull { i ->
            arr.getJSONObject(i).optString("start").takeIf { it.length == 12 }?.let { runCatching { fmt.parse(it)?.time }.getOrNull() }
        }.maxOrNull() ?: return@runCatching false
        System.currentTimeMillis() - newest < 24 * 60 * 60 * 1000L
    }.getOrDefault(false)

    /**
     * Fetches the last eight of Bing's photos (cn.bing.com, reachable from China), as the full app:
     * at most every six hours, or every half hour until today's is out. True when something new
     * arrived. Off the main thread. Old Androids do not trust Bing's root; it answers over HTTP too.
     * [newDay]: the date just changed, so the photo on hand is yesterday's whatever it says. A clock
     * set back since the last look (a TV that booted ahead of the time) makes it due as well.
     */
    fun refreshDaily(newDay: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val since = now - prefs.getLong("daily_checked", 0)
        if (!newDay && since in 0 until 6 * 60 * 60 * 1000L && (hasTodaysDaily() || since < 30 * 60 * 1000L)) return false
        return runCatching {
            // An explicitly selected photo must survive Bing's rolling eight-day history.
            val pinnedDate = selectedId.takeIf { it.startsWith("daily:") && it != LATEST_DAILY }?.removePrefix("daily:")
            val pinned = readDailyIndex().firstOrNull { it.first == pinnedDate }
            val market = if (Locale.getDefault().language == "zh") "zh-CN" else "en-US"
            val marketFile = File(dailyDir, "market")
            val before = marketFile.takeIf { it.exists() }?.readText() ?: market
            val json = JSONObject(bing("/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=$market"))
            if (before != market) dailyDir.listFiles { f -> f.name.endsWith(".jpg") && f.nameWithoutExtension != pinnedDate }?.forEach { it.delete() }
            marketFile.replaceContents(market.toByteArray())
            val images = json.getJSONArray("images")
            val index = JSONArray()
            var added = false
            for (i in 0 until images.length()) {
                val img = images.getJSONObject(i)
                val date = img.getString("startdate")
                val file = File(dailyDir, "$date.jpg")
                if (!file.exists()) {
                    val path = if (Ui.screenW > 1920) img.getString("urlbase") + "_UHD.jpg" else img.getString("url")
                    val tmp = File(file.path + ".part")
                    val c = open("https://cn.bing.com$path")
                    try {
                        c.inputStream.use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        check(tmp.renameTo(file)) { "Could not publish daily photo" }
                        added = true
                    } finally { c.disconnect(); tmp.delete() }
                }
                val copyright = img.optString("copyright")
                val title = img.optString("title").ifBlank { copyright.substringBefore(" (").ifBlank { date } }
                index.put(JSONObject().put("date", date).put("title", title).put("caption", copyright)
                    .put("start", img.optString("fullstartdate")))
            }
            if (pinned != null && (0 until index.length()).none { index.getJSONObject(it).getString("date") == pinned.first }) {
                index.put(JSONObject().put("date", pinned.first).put("title", pinned.second).put("caption", pinned.third))
            }
            File(dailyDir, "index.json").replaceContents(index.toString().toByteArray())
            val keep = (0 until index.length()).map { index.getJSONObject(it).getString("date") + ".jpg" }.toSet()
            dailyDir.listFiles { f -> f.name.endsWith(".jpg") && f.name !in keep }?.forEach { it.delete() }
            prefs.edit().putLong("daily_checked", now).apply()
            if (added) synchronized(thumbs) { thumbs.remove(LATEST_DAILY) }
            dailyFailed = false
            added
        }.onFailure { dailyFailed = true; Log.w(TAG, "daily photos unavailable", it) }.getOrDefault(false)
    }

    /**
     * Whether the last fetch of Bing's photos failed: tried again as soon as a network comes up,
     * not hours later. Lite in /system, Home at boot before Wi-Fi joined, never had the day's photo
     * until restarted (ZTE W152D, Android 11, issue #1443), as the full app before #129.
     */
    @Volatile var dailyFailed = false; private set

    private fun open(url: String): java.net.HttpURLConnection = try {
        Net.open(url).also { it.responseCode }
    } catch (e: javax.net.ssl.SSLException) {
        Net.open(url.replaceFirst("https://", "http://"))
    }

    private fun bing(path: String): String {
        val c = open("https://cn.bing.com$path")
        try { return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } } finally { c.disconnect() }
    }

    // ---- photos from the phone ----

    /** Stores an uploaded picture, at most 2560 wide, and returns its id. Off the main thread. */
    fun addPhoto(input: InputStream): String? {
        val tmp = File.createTempFile("upload", ".bin", app.cacheDir)
        return try {
            FileOutputStream(tmp).use { input.copyTo(it) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            // Bound both dimensions for low-memory devices; EXIF rotation keeps the longest side.
            val orientation = Images.exifOrientation(tmp)
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longest / sample > 2560) sample *= 2
            val decoded = BitmapFactory.decodeFile(tmp.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val bmp = Images.upright(decoded, orientation)
            val name = System.currentTimeMillis().toString(36)
            FileOutputStream(File(photoDir, "$name.jpg")).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bmp.recycle()
            synchronized(thumbs) { thumbs.remove(ROTATE_PHOTOS) }
            "photo:$name"
        } finally {
            tmp.delete()
        }
    }

    /** Only a listed photo: the id comes from the phone page (the full app's #57). */
    fun deletePhoto(id: String): Boolean {
        val photo = items.firstOrNull { it.id == id && it.kind == WallpaperKind.Photo } ?: return false
        fileFor(photo)?.delete()
        synchronized(thumbs) { thumbs.remove(id); thumbs.remove(ROTATE_PHOTOS) }
        rebuildList()
        if (selectedId == id) select(LATEST_DAILY)
        return true
    }
}
