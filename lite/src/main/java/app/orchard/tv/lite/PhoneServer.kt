package app.orchard.tv.lite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * The full app's phone page (wallpaper/PhoneServer.kt), the same page and the same requests:
 * choose a wallpaper and the screensaver, send photos and screensaver films, give a tile a picture
 * of one's own or a name, arrange Home, name the weather's city. Lite has no inputs, so their parts
 * of the page stay empty.
 *
 * It listens on the local network while Lite runs, and every address carries a random token shown
 * only on the TV, kept from one start to the next. Changes to Home go through [Ops] on the main
 * thread before the answer, so the state sent back shows them.
 */
class PhoneServer private constructor(private val context: Context, private val token: String, private val ops: Ops, port: Int) : NanoHTTPD(port) {

    /** What the page changes on Home; called on the main thread. */
    interface Ops {
        /** Home's tiles in order, folders included. */
        fun preview(): Bitmap?
        fun home(): List<AppEntry>
        fun folderApps(): Map<String, List<AppEntry>>
        fun hidden(): List<AppEntry>
        fun ownArt(app: AppEntry): Bitmap?
        fun move(key: String, target: String)
        fun moveInFolder(key: String, target: String)
        fun hide(key: String)
        fun unhide(key: String)
        fun toFolder(key: String, id: String?)
        fun outOfFolder(key: String)
        fun ungroup(id: String)
        fun renameFolder(id: String, name: String)
        fun rename(key: String, name: String?)
        fun iconsChanged()
        fun wallpaperChanged(rebake: Boolean)
        fun settingsChanged()
        fun weatherChanged()
        /** Every app Kids mode can show, in Home's order. */
        fun kidsCandidates(): List<AppEntry>
    }

    override fun serve(session: IHTTPSession): Response {
        val prefix = "/$token"
        val uri = session.uri
        if (uri != prefix && !uri.startsWith("$prefix/")) return text(Response.Status.NOT_FOUND, "Not found")
        // Relative page assets need the token URL to end in a slash.
        if (uri == prefix && session.method == Method.GET) {
            return newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "").apply {
                addHeader("Location", "$prefix/")
                addHeader("Cache-Control", "no-store")
            }
        }
        val path = uri.removePrefix(prefix).ifEmpty { "/" }
        val post = session.method == Method.POST
        return runCatching {
            // Kids and Elders mode: nothing changes from here without the parental PIN, as in the full app.
            if (post && path != "/api/kids/unlock" && (path.startsWith("/api/kids/") || onMain { Kids.active }) &&
                !pinOk(session.headers["x-aerial-pin"])
            ) {
                val info = if (path == "/api/videos/send" || path == "/api/videos/check" || path == "/api/kids/questions") JSONObject() else state()
                return json(info.put("saved", false).put("kidsLocked", true)).apply {
                    // The rejected POST body was not consumed; do not reuse this socket for the next request.
                    closeConnection(true)
                }
            }
            when {
                path == "/feedback.html" -> newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "").apply {
                    addHeader("Location", GithubFeedback.URL)
                    addHeader("Cache-Control", "no-store")
                    addHeader("Referrer-Policy", "no-referrer")
                }
                path == "/api/feedback" || path.startsWith("/api/feedback/") ->
                    text(Response.Status.GONE, "Feedback has moved to GitHub Issues").apply { closeConnection(true) }

                path == "/" -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page())
                    .apply { addHeader("Cache-Control", "no-store") }
                path == "/halo.js" || path == "/parent-quiz.js" -> asset("web$path", "application/javascript")
                    .apply { addHeader("Cache-Control", "no-store") }
                path.matches(Regex("/icons/[a-z-]+\\.svg")) -> asset("web$path", "image/svg+xml")
                path == "/api/halo/donate-wechat.png" -> {
                    val mark = WeChatAppreciation.markPng(context.resources, R.raw.donate_wechat)
                    if (mark == null) text(Response.Status.INTERNAL_ERROR, "Image unavailable") else stream("image/png", mark)
                }
                path == "/api/halo/wechat-appreciation.jpg" ->
                    stream("image/jpeg", context.resources.openRawResource(R.raw.donate_wechat).use { it.readBytes() })
                path == "/api/halo/home-preview.jpg" -> {
                    val preview = onMain { ops.preview() }
                    if (preview == null) text(Response.Status.SERVICE_UNAVAILABLE, "Preview not ready")
                    else try {
                        jpeg(preview, 78, "no-store").apply { addHeader("X-Halo-Preview", "desktop") }
                    } finally { preview.recycle() }
                }
                path == "/api/halo/bing" -> json(PhoneOnlineLibrary.page(
                    context, session.parms["page"]?.toIntOrNull() ?: 0, session.parms["category"].orEmpty().take(32)
                ))
                path == "/api/halo/bing/original" -> json(PhoneOnlineLibrary.original(session.parms["date"].orEmpty()))
                post && path == "/api/halo/bing/apply" -> {
                    val fields = form(session)
                    val request = onMain { Wallpapers.beginOnlineRequest() }
                    var temp: java.io.File? = null
                    val saved = try {
                        val staged = runCatching {
                            val (bytes, _) = PhoneOnlineLibrary.picture(fields["date"].orEmpty())
                            val photo = Wallpapers.onlinePicture(bytes) ?: error("Image could not be decoded")
                            try { Wallpapers.prepareOnline(photo) } finally { photo.recycle() }
                        }.getOrNull()
                        temp = staged
                        staged != null && onMain { Wallpapers.commitOnline(staged, request)?.also { ops.wallpaperChanged(true) } != null }
                    } finally {
                        temp?.delete()
                        Wallpapers.finishOnlineRequest(request)
                    }
                    json(state().put("saved", saved))
                }
                post && path == "/api/halo/update-apk" -> {
                    val reason = if (onMain { Kids.active }) "restricted"
                        else LiteUpdate.receive(context, session.inputStream, session.headers["content-length"]?.toLongOrNull() ?: 0L)
                    if (reason == "ready") LiteOnlineUpdates.refreshUploaded(context)
                    json(JSONObject().put("saved", reason == "ready").put("reason", reason).put("result", reason)).apply { closeConnection(true) }
                }
                post && path == "/api/halo/settings" -> {
                    val fields = form(session)
                    val saved = onMain { setHalo(fields["key"], fields["value"]) }
                    json(state().put("saved", saved))
                }
                post && path == "/api/kids/unlock" -> {
                    val ok = pinOk(form(session)["pin"])
                    json(state().put("saved", ok).put("pinRight", ok))
                }
                post && path == "/api/kids/allow" -> {
                    val minutes = form(session)["minutes"]?.toIntOrNull()
                    onMain { Kids.allow(minutes?.takeIf { it > 0 }) }
                    json(state().put("saved", true))
                }
                post && path == "/api/kids/questions" -> {
                    if (!ParentQuizStore.acceptsLength(session.headers["content-length"])) {
                        json(JSONObject().put("error", "invalid")).apply { closeConnection(true); addHeader("Cache-Control", "no-store") }
                    } else json(ParentQuizStore.manage(context, form(session))).apply { addHeader("Cache-Control", "no-store") }
                }
                post && path == "/api/kids/config" -> kidsConfig(form(session))
                post && path == "/api/kids/leave" -> {
                    onMain { Kids.leave() }
                    json(state().put("saved", true))
                }
                post && path == "/api/kids/start" -> {
                    val can = onMain { Kids.enabled && Kids.allowed.isNotEmpty() }
                    if (can) onMain { Kids.start() }
                    json(state().put("saved", can))
                }
                path == "/api/state" -> json(state())
                session.method == Method.GET && path == "/api/diagnostics/summary" -> json(GithubFeedback.summary(
                    BuildConfig.VERSION_NAME, "Lite", "${Ui.screenW}x${Ui.screenH}",
                    guardDiagnostics() + "\n" + "Weather: enabled=${LiteSettings.showWeather}, shown=${Weather.now != null}, chosen=${Weather.chosen}",
                ))
                path == "/api/diagnostics" -> text(Response.Status.OK, GithubFeedback.sanitize(diagnostics()))
                path.startsWith("/thumb/") -> thumb(java.net.URLDecoder.decode(path.removePrefix("/thumb/"), "UTF-8"))
                post && path == "/api/wallpaper" -> {
                    val id = form(session)["id"].orEmpty()
                    val known = id == Wallpapers.LATEST_DAILY || id == Wallpapers.ROTATE_PHOTOS || Wallpapers.items.any { it.id == id }
                    if (known) onMain { Wallpapers.select(id); ops.wallpaperChanged(rebake = true) }
                    json(state())
                }
                post && path == "/api/screensaver" -> {
                    val key = form(session)["mode"]
                    val mode = ScreensaverMode.entries.firstOrNull { it.key == key }
                    if (mode != null) onMain { Wallpapers.chooseScreensaver(mode); ops.settingsChanged() }
                    json(state())
                }
                post && path == "/api/setting" -> {
                    val f = form(session)
                    val on = f["on"] == "1"
                    val known = when (f["key"]) {
                        "showWeather" -> { onMain { LiteSettings.chooseShowWeather(on); ops.settingsChanged() }; true }
                        "screensaverClock" -> { onMain { LiteSettings.chooseScreensaverClock(on); ops.settingsChanged() }; true }
                        else -> false
                    }
                    json(state().put("saved", known))
                }
                post && path == "/api/focus" -> {
                    val style = FocusStyle.of(form(session)["style"])
                    onMain { LiteSettings.chooseFocusStyle(style); ops.settingsChanged() }
                    json(state())
                }
                post && path == "/api/delete" -> {
                    val id = form(session)["id"].orEmpty()
                    onMain { if (Wallpapers.deletePhoto(id)) ops.wallpaperChanged(rebake = true) }
                    json(state())
                }
                post && path == "/api/upload" -> upload(session)
                post && path == "/api/videos/check" -> checkVideo(session)
                post && path == "/api/videos/send" -> video(session)
                post && path == "/api/videos/delete" -> {
                    val removed = ScreensaverVideos.delete(context, form(session)["id"].orEmpty())
                    json(state().put("removed", removed))
                }
                path.startsWith("/tile/") -> tile(java.net.URLDecoder.decode(path.removePrefix("/tile/"), "UTF-8"), own = session.parameters["art"]?.firstOrNull() == "own")
                path.startsWith("/library/") -> libraryPicture(java.net.URLDecoder.decode(path.removePrefix("/library/"), "UTF-8"), session.parameters["c"]?.firstOrNull(), session.parameters["from"]?.firstOrNull()?.takeIf { it.isNotEmpty() })
                post && path == "/api/icon" -> icon(session)
                post && path == "/api/app/name" -> {
                    val f = form(session)
                    val key = f["app"].orEmpty()
                    val saved = installed(key)
                    if (saved) onMain { ops.rename(key, f["name"]) }
                    json(state().put("saved", saved))
                }
                post && path == "/api/layout" -> layout(form(session))
                post && path == "/api/folder/name" -> {
                    val f = form(session)
                    val id = f["id"].orEmpty()
                    val name = f["name"].orEmpty().trim().take(FOLDER_NAME_MAX)
                    val known = onMain { ops.home().any { it.folder?.id == id } }
                    if (known && name.isNotEmpty()) onMain { ops.renameFolder(id, name) }
                    json(state().put("saved", known && name.isNotEmpty()))
                }
                path == "/api/library/all" -> json(libraryCatalog())
                post && path == "/api/icon/pick" -> {
                    val f = form(session)
                    val pkg = f["app"].orEmpty()
                    val pick = when (f["pick"]) {
                        "library" -> IconLibrary.Pick.Library
                        "own" -> IconLibrary.Pick.Own
                        else -> null
                    }
                    val choice = f["choice"]?.takeIf { it.isNotEmpty() }
                    val from = f["from"]?.takeIf { it.isNotEmpty() && it != pkg }
                    val picture = if (pick == IconLibrary.Pick.Library && choice != null) {
                        IconLibrary.catalog()[from ?: pkg]?.firstOrNull { it.id == choice }
                    } else null
                    val ok = installed(pkg) && pick != null && when {
                        pick != IconLibrary.Pick.Library -> from == null
                        choice == null -> from == null && IconLibrary.choices(pkg).isNotEmpty()
                        picture != null -> IconLibrary.fetchPicture(picture)
                        else -> false
                    }
                    if (ok) {
                        CustomIcons.clear(pkg)
                        // Kept even for the library: a firmware app drawn as Aerial's own tile
                        // takes it only when picked, as in the full app.
                        IconLibrary.choose(pkg, pick, choice, from)
                        onMain { ops.iconsChanged() }
                    }
                    json(state().put("saved", ok))
                }
                post && path == "/api/icon/reset" -> {
                    val pkg = form(session)["app"].orEmpty()
                    if (installed(pkg)) { CustomIcons.clear(pkg); onMain { ops.iconsChanged() } }
                    json(state())
                }
                post && path == "/api/weather/city" -> {
                    val name = form(session)["name"].orEmpty()
                    val found = name.isNotBlank() && Weather.choose(name)
                    if (found) onMain { ops.weatherChanged() }
                    json(state().put("found", found))
                }
                post && path == "/api/weather/auto" -> {
                    Weather.useNetworkLocation()
                    onMain { ops.weatherChanged() }
                    json(state())
                }
                else -> text(Response.Status.NOT_FOUND, "Not found")
            }
        }.getOrElse {
            Log.w(TAG, "request failed", it)
            if (it is MainThreadTimeout) text(Response.Status.SERVICE_UNAVAILABLE, "result unknown").apply {
                // Earlier steps in this request may already have committed even if its queued block did not start.
                addHeader("X-Halo-Main-Outcome", "unknown")
                addHeader("Cache-Control", "no-store")
            } else text(Response.Status.INTERNAL_ERROR, "error")
        }
    }

    private fun page(): String = context.assets.open("web/index.html").bufferedReader().use { it.readText() }
        .replace("<script src=\"halo.js\"></script>", "<script>window.haloLite=true;</script><script src=\"halo.js\"></script>")
        .replace("{{DEVICE}}", Build.MODEL.replace("_", " "))

    private fun stream(type: String, bytes: ByteArray): Response =
        newFixedLengthResponse(Response.Status.OK, type, ByteArrayInputStream(bytes), bytes.size.toLong())

    private fun asset(path: String, type: String): Response =
        stream(type, context.assets.open(path).use { it.readBytes() })

    private fun haloSettings() = JSONObject()
        .put("version", BuildConfig.VERSION_NAME)
        .put("edition", "Lite")
        .put("oneRowHome", LiteSettings.oneRowHome).put("homeColumns", LiteSettings.homeColumns)
        .put("peekNextRow", LiteSettings.peekNextRow).put("showAllNames", LiteSettings.showAllNames).put("appNameStyle", LiteSettings.appNameStyle)
        .put("plateStyle", if (LiteSettings.homePlate) 0 else 2).put("focusStyle", LiteSettings.focusStyle.key)
        .put("compactDockCorners", LiteSettings.compactDockCorners)
        .put("dockSize", LiteSettings.dockSize)
        .put("settingsIconPosition", LiteSettings.settingsIconPosition)
        .put("settingsIconVisibility", LiteSettings.settingsIconVisibility)
        .put("clockTextColor", LiteSettings.desktopTextColor).put("clockPosition", LiteSettings.clockPosition)
        .put("clockSizeMode", LiteSettings.clockSizeMode).put("clockHours", LiteSettings.clockHours.key)
        .put("showHomeGreeting", LiteSettings.showHomeGreeting).put("showHomeTime", LiteSettings.showHomeTime)
        .put("showHomeDate", LiteSettings.showHomeDate).put("flipClock24Hour", LiteSettings.flipClock24Hour)
        .put("flipClockSeconds", LiteSettings.flipClockSeconds)
        .put("flipClockSecondsStyle", LiteSettings.flipClockSecondsStyle)
        .put("showLunarDate", LiteSettings.showLunarDate).put("showWeather", LiteSettings.showWeather)
        .put("showDeviceCapacity", LiteSettings.showDeviceCapacity).put("screensaverMinutes", LiteSettings.screensaverMinutes)
        .put("backStartsScreensaver", LiteSettings.backStartsScreensaver).put("screensaverClock", LiteSettings.screensaverClock)
        .put("uiSounds", LiteSettings.uiSounds.key)
            .put("autoCleanIdle", LiteSettings.autoCleanIdle)

    private fun setHalo(key: String?, raw: String?): Boolean {
        val n = raw?.toIntOrNull()
        val on = when (raw) { "true" -> true; "false" -> false; else -> null }
        when (key) {
            "oneRowHome" -> LiteSettings.chooseOneRowHome(on ?: return false)
            "homeColumns" -> LiteSettings.chooseHomeColumns(n?.takeIf { it in LiteSettings.HOME_COLUMNS } ?: return false)
            "peekNextRow" -> LiteSettings.choosePeekNextRow(on ?: return false)
            "appNameStyle" -> LiteSettings.chooseAppNameStyle(n?.takeIf { it in 0..2 } ?: return false)
            "showAllNames" -> LiteSettings.chooseShowAllNames(on ?: return false)
            "plateStyle" -> LiteSettings.chooseHomePlate(when (n) { 0 -> true; 2 -> false; else -> return false })
            "focusStyle" -> LiteSettings.chooseFocusStyle(FocusStyle.entries.firstOrNull { it.key == raw } ?: return false)
            "clockTextColor" -> LiteSettings.chooseDesktopTextColor(n?.takeIf { it in 0..2 } ?: return false)
            "compactDockCorners" -> LiteSettings.chooseCompactDockCorners(on ?: return false)
            "dockSize" -> LiteSettings.chooseDockSize(n?.takeIf { it in 0..2 } ?: return false)
            "settingsIconPosition" -> LiteSettings.chooseSettingsIconPosition(n?.takeIf { it in 0..2 } ?: return false)
            "settingsIconVisibility" -> LiteSettings.chooseSettingsIconVisibility(n?.takeIf { it in 0..2 } ?: return false)
            "clockPosition" -> LiteSettings.chooseClockPosition(n?.takeIf { it in 0..3 } ?: return false)
            "clockSizeMode" -> LiteSettings.chooseClockSizeMode(n?.takeIf { it in 0..2 } ?: return false)
            "clockHours" -> LiteSettings.chooseClockHours(ClockHours.entries.firstOrNull { it.key == raw } ?: return false)
            "showHomeGreeting" -> LiteSettings.chooseShowHomeGreeting(on ?: return false)
            "showHomeTime" -> LiteSettings.chooseShowHomeTime(on ?: return false)
            "showHomeDate" -> LiteSettings.chooseShowHomeDate(on ?: return false)
            "flipClock24Hour" -> LiteSettings.chooseFlipClock24Hour(on ?: return false)
            "flipClockSeconds" -> LiteSettings.chooseFlipClockSeconds(on ?: return false)
            "flipClockSecondsStyle" -> LiteSettings.chooseFlipClockSecondsStyle(n?.takeIf { it in 0..1 } ?: return false)
            "showLunarDate" -> LiteSettings.chooseShowLunarDate(on ?: return false)
            "showWeather" -> LiteSettings.chooseShowWeather(on ?: return false)
            "showDeviceCapacity" -> LiteSettings.chooseShowDeviceCapacity(on ?: return false)
            "screensaverMinutes" -> LiteSettings.chooseScreensaverMinutes(n?.takeIf { it in LiteSettings.screensaverChoices } ?: return false)
            "backStartsScreensaver" -> LiteSettings.chooseBackStartsScreensaver(on ?: return false)
            "screensaverClock" -> LiteSettings.chooseScreensaverClock(on ?: return false)
            "autoCleanIdle" -> LiteSettings.chooseAutoCleanIdle(raw == "true")
            "uiSounds" -> { LiteSettings.chooseUiSounds(UiSounds.of(raw) ?: return false); Sounds.prepare() }
            else -> return false
        }
        ops.settingsChanged()
        return true
    }

    /** Every app Lite lists, by the name Home shows. */
    private fun loaded(): List<AppEntry> = onMain { (ops.home().filter { it.folder == null } + ops.folderApps().values.flatten() + ops.hidden()).distinctBy { it.key } }

    private fun state(): JSONObject {
        val selected = Wallpapers.selectedId
        val list = JSONArray()
        Wallpapers.items.forEach { w ->
            list.put(JSONObject().put("id", w.id).put("kind", w.kind.name.lowercase()).put("title", w.title).put("caption", w.caption ?: "").put("version", Wallpapers.contentRevision(w.id)))
        }
        return JSONObject()
            .put("halo", onMain { haloSettings() })
            .put("selected", selected)
            .put("wallpaperVersion", if (selected == Wallpapers.ROTATE_PHOTOS || selected == Wallpapers.LATEST_DAILY)
                Wallpapers.previewKey(selected) else Wallpapers.contentRevision(selected))
            .put("latestDaily", Wallpapers.LATEST_DAILY)
            .put("rotatePhotos", Wallpapers.ROTATE_PHOTOS)
            .put("screensaver", Wallpapers.screensaver.key)
            .put("screensaverFollows", Wallpapers.screensaverFollows)
            .put("videos", JSONArray().apply {
                ScreensaverVideos.all(context).forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
            })
            .put("videoRoom", ScreensaverVideos.room(context))
            .put("focusStyle", LiteSettings.focusStyle.key)
            .put("kids", onMain { kidsState() })
            .put("showWeather", LiteSettings.showWeather)
            .put("screensaverClock", LiteSettings.screensaverClock)
            .put("wallpapers", list)
            .put("apps", JSONArray().apply {
                // By the name Home shows; [default] is the one a blank name goes back to.
                loaded().sortedBy { it.label }.forEach { a ->
                    val own = AppNames.of(a.key)
                    val icon = when {
                        CustomIcons.has(a.key) -> "custom"
                        IconLibrary.has(a.key) && AppCatalog.usesLibrary(a.key) -> "library"
                        else -> "own"
                    }
                    put(JSONObject().put("key", a.key).put("label", a.label).put("default", if (own != null) appLabel(a.key) ?: a.label else a.label)
                        .put("name", own ?: "")
                        .put("custom", CustomIcons.has(a.key)).put("library", IconLibrary.has(a.key)).put("icon", icon)
                        .put("choices", libraryChoices(a.key, icon == "library"))
                        .put("stamp", CustomIcons.stamp(a.key) + IconLibrary.stamp(a.key) + icon.hashCode()))
                }
            })
            .put("layout", layoutState())
            .put("devices", JSONArray())
            .put("inputs", JSONArray())
            .put("folders", JSONArray().apply {
                onMain { ops.home().filter { it.folder != null } }.forEach { e ->
                    val f = e.folder ?: return@forEach
                    put(JSONObject().put("id", f.id).put("key", e.key).put("name", f.name).put("count", f.apps.size).put("stamp", e.tile.hashCode()))
                }
            })
            .put("weather", JSONObject().apply {
                put("place", Weather.place ?: "")
                put("chosen", Weather.chosen)
                Weather.now?.let { put("celsius", it.celsius); put("kind", it.kind.name.lowercase()); put("day", it.day) }
            })
    }

    /** The app's own label, under any name typed here. */
    private fun appLabel(pkg: String): String? = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    /** Home in order, each folder's apps and the hidden apps, by the names Home shows. */
    private fun layoutState(): JSONObject = onMain {
        fun tile(e: AppEntry) = JSONObject().put("key", e.key).put("label", e.label)
            .put("kind", if (e.folder != null) "folder" else "app")
            .put("stamp", if (e.folder != null) e.tile.hashCode().toLong() else CustomIcons.stamp(e.key) + IconLibrary.stamp(e.key))
            .apply { e.folder?.let { put("id", it.id) } }
        val folders = JSONObject()
        ops.folderApps().forEach { (id, apps) -> folders.put(id, JSONArray().apply { apps.forEach { put(tile(it)) } }) }
        // With the parental PIN on, hidden apps stay hidden from here, as on the TV.
        val locked = LiteSettings.locked
        JSONObject()
            .put("home", JSONArray().apply { ops.home().forEach { put(tile(it)) } })
            .put("folders", folders)
            .put("hidden", JSONArray().apply { if (!locked) ops.hidden().forEach { put(tile(it)) } })
            .put("hiddenCount", ops.hidden().size)
            .put("columns", LiteSettings.homeColumns)
            .put("locked", locked)
            .put("ready", ops.home().isNotEmpty())
    }

    /** One step of arranging Home from the phone, as the full app's: move, movein, hide, unhide, folder, unfolder, ungroup. */
    private fun layout(f: Map<String, String>): Response {
        val key = f["key"].orEmpty()
        val target = f["target"].orEmpty()
        val folder = f["folder"].orEmpty()
        val saved = onMain {
            val known = (ops.home() + ops.folderApps().values.flatten() + ops.hidden()).map { it.key }.toSet()
            val step: (() -> Unit)? = when (f["op"]) {
                "move" -> if (key in known && target in known) ({ ops.move(key, target) }) else null
                "movein" -> if (key in known && target in known) ({ ops.moveInFolder(key, target) }) else null
                "hide" -> if (key in known) ({ ops.hide(key) }) else null
                "unhide" -> if (key in known && !LiteSettings.locked) ({ ops.unhide(key) }) else null
                "folder" -> if (key in known && !key.startsWith(FOLDER_KEY_PREFIX)) ({ ops.toFolder(key, folder.ifEmpty { null }) }) else null
                "unfolder" -> if (key in known) ({ ops.outOfFolder(key) }) else null
                "ungroup" -> if (folder in ops.folderApps()) ({ ops.ungroup(folder) }) else null
                else -> null
            }
            step?.invoke()
            step != null
        }
        return json(state().put("saved", saved))
    }

    /** An app on the TV: the only tiles a picture may be sent for. */
    private fun installed(pkg: String) = pkg.isNotEmpty() && loaded().any { it.key == pkg }

    /** The tile as Home shows it; with [own], as the app's own art would draw it. */
    private fun tile(key: String, own: Boolean): Response {
        val app = onMain { (ops.home() + ops.folderApps().values.flatten() + ops.hidden()).firstOrNull { it.key == key } }
            ?: return text(Response.Status.NOT_FOUND, "")
        // A pick or an upload replies before Home's asynchronous reload: drawn from the saved
        // picture or the pick, so the phone does not cache the old tile under the new URL.
        val isApp = app.folder == null
        val library = isApp && !own && IconLibrary.has(key)
        val picked = if (own || !isApp) null
            else CustomIcons.load(key) ?: if (library && AppCatalog.usesLibrary(key)) IconLibrary.load(key) else null
        val owned = picked ?: if (isApp && (own || library)) ops.ownArt(app) else null
        val art = owned ?: app.tile
        // Flattened onto black: the cut corners would turn black in a JPEG anyway.
        val flat = Bitmap.createBitmap(art.width, art.height, Bitmap.Config.RGB_565)
        return try {
            android.graphics.Canvas(flat).apply { drawColor(Color.BLACK); drawBitmap(art, 0f, 0f, null) }
            jpeg(flat, 85)
        } finally {
            flat.recycle()
            // Decoded for this request only; Home's shared app.tile remains alive.
            owned?.recycle()
        }
    }

    /** The library's pictures of an app on this TV, as the full app's PhoneServer.libraryChoices. */
    private fun libraryChoices(pkg: String, inUse: Boolean) = JSONArray().apply {
        val on = IconLibrary.chosen(pkg)?.id
        val borrowed = IconLibrary.borrowed(pkg)
        IconLibrary.choices(pkg).forEach { c ->
            put(JSONObject().put("id", c.id).put("by", IconLibrary.credits.optJSONObject(c.by) ?: JSONObject())
                .put("on", inUse && borrowed == null && c.id == on))
        }
        // Another app's picture given to this one, with the app it is from (as the full app).
        if (borrowed != null && IconLibrary.file(pkg, borrowed.second.id, borrowed.first) != null) {
            val c = borrowed.second
            put(JSONObject().put("id", c.id).put("from", borrowed.first).put("by", IconLibrary.credits.optJSONObject(c.by) ?: JSONObject())
                .put("on", inUse && c.id == on))
        }
    }

    /** The whole icon library for the phone page's picker (#1486), as the full app. */
    private fun libraryCatalog(): JSONObject = JSONObject()
        .put("base", IconLibrary.PICTURES)
        .put("apps", JSONArray().apply {
            IconLibrary.catalog().toSortedMap().forEach { (pkg, choices) ->
                put(JSONObject().put("app", pkg).put("name", IconLibrary.names.optJSONObject(pkg)).put("choices", JSONArray().apply {
                    choices.forEach { put(JSONObject().put("id", it.id).put("p", it.path)) }
                }))
            }
        })

    private fun libraryPicture(pkg: String, choice: String?, from: String?): Response {
        val f = IconLibrary.file(pkg, choice, from) ?: return text(Response.Status.NOT_FOUND, "")
        val type = if (f.name.endsWith(".png")) "image/png" else "image/jpeg"
        return newFixedLengthResponse(Response.Status.OK, type, f.inputStream(), f.length()).apply { addHeader("Cache-Control", "max-age=600") }
    }

    private fun icon(session: IHTTPSession): Response {
        if (tooLarge(session)) return text(Response.Status.BAD_REQUEST, "too large")
        val files = HashMap<String, String>()
        session.parseBody(files)
        val pkg = session.parameters["app"]?.firstOrNull().orEmpty()
        if (!installed(pkg)) return text(Response.Status.BAD_REQUEST, "unknown app")
        val f = files.values.map(::File).firstOrNull { it.exists() && it.length() > 0 } ?: return text(Response.Status.BAD_REQUEST, "no picture")
        val saved = f.inputStream().use { CustomIcons.save(pkg, it, context.cacheDir) }
        if (saved) onMain { ops.iconsChanged() }
        return json(state().put("saved", saved))
    }

    private fun thumb(id: String): Response {
        val bmp = Wallpapers.thumbnail(id) ?: return text(Response.Status.NOT_FOUND, "")
        return jpeg(bmp, 82)
    }

    private fun jpeg(bmp: Bitmap, quality: Int, cacheControl: String = "max-age=600"): Response {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val bytes = out.toByteArray()
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(bytes), bytes.size.toLong()).apply {
            addHeader("Cache-Control", cacheControl)
        }
    }

    private fun upload(session: IHTTPSession): Response {
        if (tooLarge(session)) return text(Response.Status.BAD_REQUEST, "too large")
        val files = HashMap<String, String>()
        session.parseBody(files)
        var added = 0
        // NanoHTTPD keeps each part in a temp file; several photos arrive as photo, photo1, photo2...
        files.values.forEach { path ->
            val f = File(path)
            if (f.exists() && f.length() > 0 && f.inputStream().use { Wallpapers.addPhoto(it) } != null) added++
        }
        if (added > 0) onMain { ops.wallpaperChanged(rebake = false) }
        return json(state().put("added", added))
    }

    private fun checkVideo(session: IHTTPSession): Response {
        val length = session.parameters["size"]?.firstOrNull()?.toLongOrNull() ?: 0L
        val name = session.parameters["name"]?.firstOrNull().orEmpty()
        val error = ScreensaverVideos.uploadError(context, name, length)
        return json(JSONObject().put("error", error?.key ?: JSONObject.NULL))
    }

    /**
     * One film per request, its bytes as the body and its name in the address. Not through
     * [IHTTPSession.parseBody]: that writes the body to the cache, copies the file part out again and
     * maps the whole body into memory, which a 2 GB film on a 32-bit TV cannot afford (#1164).
     */
    private fun video(session: IHTTPSession): Response {
        val length = session.headers["content-length"]?.toLongOrNull() ?: 0L
        val name = session.parameters["name"]?.firstOrNull().orEmpty()
        val result = ScreensaverVideos.receive(context, session.inputStream, length, name)
        // Send the disk result independently of any desktop or phone state refresh.
        return json(JSONObject().put("saved", result.video != null)
            .put("error", result.error?.key ?: JSONObject.NULL)
            .put("videoId", result.video?.id ?: JSONObject.NULL)).apply { closeConnection(true) }
    }

    private fun guardDiagnostics(): String =
        "Home Guard: supported=${LiteHomeGuard.supported()}, default_home=${LiteHomeGuard.isDefaultHome(context)}, " +
            "authorized=${LiteHomeGuard.authorized(context)}, connected=${LiteHomeGuard.connected()}"

    private fun diagnostics(): String = buildString {
        appendLine("Halo TV     ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) lite, package ${context.packageName}")
        appendLine("Device      ${Build.MANUFACTURER} / ${Build.MODEL} (device ${Build.DEVICE})")
        appendLine("Android     ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Screen      ${Ui.screenW}x${Ui.screenH}")
        appendLine(guardDiagnostics())
        appendLine("Wallpaper   ${Wallpapers.selectedId}  screensaver=${Wallpapers.screensaver.key}  after=${LiteSettings.screensaverMinutes}")
        appendLine("Settings    focus=${LiteSettings.focusStyle.key} one_row=${LiteSettings.oneRowHome} columns=${LiteSettings.homeColumns} peek=${LiteSettings.peekNextRow} plate=${LiteSettings.homePlate} names=${LiteSettings.showAllNames} boot_app=${LiteSettings.bootApp}")
        appendLine("Apps        ${loaded().size}")
    }

    // NanoHTTPD writes the whole body to the cache before we see it; keep a stray upload from filling the TV.
    private fun tooLarge(session: IHTTPSession): Boolean {
        val length = session.headers["content-length"]?.toLongOrNull() ?: return true
        return length <= 0 || length > MAX_UPLOAD
    }

    private fun form(session: IHTTPSession): Map<String, String> {
        session.parseBody(HashMap())
        return session.parameters.mapValues { it.value.firstOrNull().orEmpty() }
    }

    /** As the full app: five wrong PINs in a row and none is taken for a minute. */
    @Synchronized
    private fun pinOk(pin: String?): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (pin.isNullOrEmpty() || now < pinRestUntil) return false
        if (LiteSettings.pinMatches(pin)) { pinMisses = 0; return true }
        if (++pinMisses >= 5) { pinMisses = 0; pinRestUntil = now + 60_000L }
        return false
    }
    @Volatile private var pinMisses = 0
    @Volatile private var pinRestUntil = 0L

    private fun kidsState(): JSONObject {
        val now = System.currentTimeMillis()
        return JSONObject()
            .put("enabled", Kids.enabled)
            .put("active", Kids.active)
            .put("kind", Kids.kind.key)
            .put("pinSet", LiteSettings.pinSet)
            .put("pinArrows", LiteSettings.pinArrows)
            .put("usedMin", Kids.usage.usedMs / 60_000L)
            .put("limitMin", Kids.limitToday(now))
            .put("allowUntil", Kids.usage.allowUntil.takeIf { it > now } ?: 0L)
            .put("lock", when (Kids.lock) { is KidsLock.Break -> "break"; KidsLock.Quiz -> "quiz"; KidsLock.DayUsed -> "day"; KidsLock.Late -> "late"; null -> "" })
            .put("startMinute", Kids.rules.startMinute)
            .put("endMinute", Kids.rules.endMinute)
            // The whole setup, for the page's editor, as in the full app.
            .put("blockOthers", Kids.blockOthers)
            .put("guard", false)
            .put("weekdayMinutes", Kids.rules.weekdayMinutes)
            .put("weekendMinutes", Kids.rules.weekendMinutes)
            .put("breakEvery", Kids.rules.breakEvery)
            .put("breakMinutes", Kids.rules.breakMinutes)
            .put("breakRequiresQuiz", Kids.rules.breakRequiresQuiz)
            .put("allowed", JSONArray(Kids.allowed))
            .put("kidsAllowed", JSONArray(Kids.allowedFor(KidsKind.Kids)))
            .put("eldersAllowed", JSONArray(Kids.allowedFor(KidsKind.Elders)))
            .put("quizRewardMax", Kids.quizRewardMax)
            .put("elderReminderMinutes", Kids.elderReminderMinutes)
            .put("candidates", JSONArray().apply {
                ops.kidsCandidates().forEach { put(JSONObject().put("key", it.key).put("label", it.label).put("source", false)) }
            })
    }

    /** The full app's PhoneServer.kidsConfig: the mode set up from the phone, all of it valid or nothing. */
    private fun kidsConfig(f: Map<String, String>): Response {
        if ("breakRequiresQuiz" in f && f["breakRequiresQuiz"] !in setOf("0", "1") ||
            "breakMinutes" in f && f["breakMinutes"]?.toIntOrNull()?.let { it in 0..120 } != true
        ) return json(state().put("saved", false))
        fun int(key: String, default: Int) = f[key]?.trim()?.toIntOrNull() ?: default
        val ok = onMain {
            val current = Kids.rules
            val rules = KidsRules(
                int("weekday", current.weekdayMinutes), int("weekend", current.weekendMinutes),
                int("start", current.startMinute).let { start ->
                    val end = int("end", current.endMinute)
                    if (end > 0) start.coerceAtMost(end - 1) else start
                }, int("end", current.endMinute),
                int("breakEvery", current.breakEvery), int("breakMinutes", current.breakMinutes),
                f["breakRequiresQuiz"]?.let { it == "1" } ?: current.breakRequiresQuiz,
            )
            val known = ops.kidsCandidates().mapTo(HashSet()) { it.key }
            val kind = KidsKind.of(f["kind"] ?: Kids.kind.key)
            val allowed = f["allowed"]?.lines()?.map { it.trim() }?.filter { it in known }?.distinct() ?: Kids.allowedFor(kind)
            val enter = f["editOnly"] == "0" && f["enabled"] == "1"
            if ((kind == KidsKind.Kids && !rules.valid) || (enter && allowed.isEmpty())) return@onMain false
            if (!enter && Kids.active && Kids.kind == kind && allowed.isEmpty()) return@onMain false
            if (kind == KidsKind.Kids) {
                Kids.chooseRules(rules)
                Kids.chooseQuizRewardMax(int("quizRewardMax", Kids.quizRewardMax))
            } else Kids.chooseElderReminder(int("elderReminderMinutes", Kids.elderReminderMinutes))
            Kids.chooseAllowed(allowed, kind)
            if (enter) {
                Kids.chooseKind(kind)
                Kids.chooseEnabled(true)
                Kids.start()
            }
            Kids.changedElsewhere()
            true
        }
        return json(state().put("saved", ok))
    }

    private fun json(o: JSONObject) = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", o.toString())

    private fun text(status: Response.Status, msg: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)

    companion object {
        const val PORT = 8790
        private const val TAG = "AerialLite"
        private const val MAX_UPLOAD = 200L * 1024 * 1024
        private const val FOLDER_NAME_MAX = 24
        private val main = Handler(Looper.getMainLooper())

        @Volatile
        private var running: PhoneServer? = null

        /** Runs [block] on the main thread and waits for it, as the full app's runBlocking(Dispatchers.Main). */
        fun <T> onMain(block: () -> T): T {
            if (Looper.myLooper() == Looper.getMainLooper()) return block()
            return MainThreadCall.run(post = { main.post(it) }, timeoutMs = 15_000L, block = block)
        }

        /**
         * Listens for as long as Lite runs, so a phone or computer can open the page at any time.
         * On the full app's port, or the next free one: a TV with both (trying Lite beside the
         * full app) has the full app's page there already.
         */
        @Synchronized
        fun listen(context: Context, ops: Ops): PhoneServer? {
            running?.let { if (it.isAlive) return it }
            for (port in PORT until PORT + 10) {
                val server = PhoneServer(context.applicationContext, token(context), ops, port)
                if (runCatching { server.start(ScreensaverVideos.UPLOAD_IDLE_MS, true) }.isSuccess) {
                    running = server
                    return server
                }
            }
            Log.w(TAG, "phone page: no free port")
            return null
        }

        @Synchronized
        fun stop() {
            running?.stop()
            running = null
        }

        /** The address to put in the QR code, or null offline. Off the main thread. */
        fun address(context: Context): String? {
            val ip = lanAddress() ?: return null
            val server = running ?: return null
            return "http://$ip:${server.listeningPort}/${server.token}/"
        }

        private fun token(context: Context): String {
            val prefs = context.getSharedPreferences("phone_page", Context.MODE_PRIVATE)
            prefs.getString("token", null)?.takeIf { it.length == 8 }?.let { return it }
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            val rnd = SecureRandom()
            return (1..8).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("").also { prefs.edit().putString("token", it).apply() }
        }

        /**
         * The TV's address on the home network: Ethernet or Wi-Fi first, never a proxy app's tunnel
         * (198.18.0.0/15, the full app's issue #667). ConnectivityManager's networks are Android
         * 5.0; the interfaces work everywhere.
         */
        fun lanAddress(): String? = runCatching {
            val candidates = NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && isPhysicalLanName(it.name) }
                .flatMap { iface -> iface.inetAddresses.toList().map { iface.name to it } }
            selectLanAddress(candidates)
        }.getOrNull()

        internal fun selectLanAddress(candidates: List<Pair<String, java.net.InetAddress>>): String? = candidates
            .filter { isPhysicalLanName(it.first) }
            .sortedBy { if (it.first.lowercase(java.util.Locale.ROOT).startsWith("eth")) 0 else 1 }
            .map { it.second }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress && !isBenchmark(it) }
            ?.hostAddress

        /** Interface names are an imperfect fallback; reject known virtual and hotspot-only names. */
        internal fun isPhysicalLanName(name: String): Boolean {
            val n = name.lowercase(java.util.Locale.ROOT)
            return listOf("eth", "wlan", "wifi", "en").any { n.startsWith(it) } &&
                !n.startsWith("wifi-aware")
        }

        private fun isBenchmark(address: java.net.InetAddress): Boolean {
            val b = address.address
            return b.size == 4 && (b[0].toInt() and 0xff) == 198 && (b[1].toInt() and 0xfe) == 18
        }

        /** A QR code, dark modules on white, each module [scale] pixels square. */
        fun qr(text: String, scale: Int = 8): Bitmap {
            val matrix = QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, 0, 0,
                mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
            )
            val n = matrix.width
            val size = n * scale
            val px = IntArray(size * size)
            for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (matrix[x / scale, y / scale]) Color.BLACK else Color.WHITE
            return Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
        }
    }
}
