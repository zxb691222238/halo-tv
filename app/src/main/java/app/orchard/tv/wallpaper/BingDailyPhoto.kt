package app.orchard.tv.wallpaper

import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.URI

/** A small, independent standby source for the online-photo saver when the archive is unreachable. */
internal fun bingDailyPhoto(lastDate: String, get: (String, Int) -> ByteArray): Triple<ByteArray, String, String> {
    val host = "https://www.bing.com"
    val body = get("$host/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=zh-CN", 128 * 1024)
    val images = JSONObject(body.toString(Charsets.UTF_8)).getJSONArray("images")
    val choices = (0 until images.length()).mapNotNull { index ->
        val row = images.optJSONObject(index) ?: return@mapNotNull null
        val date = row.optString("startdate")
        val url = row.optString("url")
        val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
        if (!date.matches(Regex("[0-9]{8}")) || uri.scheme != null || uri.rawAuthority != null ||
            uri.rawPath != "/th" || uri.rawQuery?.startsWith("id=OHR.") != true || uri.rawFragment != null) return@mapNotNull null
        Triple(host + url, row.optString("copyright"), date)
    }
    val (url, credit, date) = (choices.filter { it.third != lastDate }.ifEmpty { choices }).randomOrNull()
        ?: error("Empty Bing daily image list")
    val bytes = get(url, 16_000_000)
    // The official /th endpoint serves JPEGs. A proxy can return an HTML error page with HTTP 200.
    require(bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
        bytes[2] == 0xff.toByte()) { "Bing daily image is not a JPEG" }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid Bing daily image" }
    return Triple(bytes, credit, date)
}
