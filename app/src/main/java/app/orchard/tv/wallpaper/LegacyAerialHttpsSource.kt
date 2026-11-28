@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orchard.tv.wallpaper

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import app.orchard.tv.system.CompatibleHttp
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import javax.net.ssl.HttpsURLConnection

/** Old Android ignores network_security_config. Use the same host-scoped CA as the film posters. */
internal class LegacyAerialHttpsSource(
    private val openConnection: (String) -> HttpsURLConnection,
) : BaseDataSource(true) {
    constructor(context: Context) : this({ url -> CompatibleHttp.openAerialThumbnail(context, url) })

    private var connection: HttpsURLConnection? = null
    private var stream: InputStream? = null
    private var address: Uri? = null
    private var left = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val c = openConnection(dataSpec.uri.toString())
        connection = c
        try {
            c.connectTimeout = 5_000
            c.readTimeout = 8_000
            c.setRequestProperty("Accept-Encoding", "identity")
            val start = dataSpec.position
            val length = dataSpec.length
            val end = if (length == C.LENGTH_UNSET.toLong()) "" else (start + length - 1).toString()
            if (start > 0 || end.isNotEmpty()) c.setRequestProperty("Range", "bytes=$start-$end")
            val status = c.responseCode
            if (status != 200 && status != 206) throw IOException("Film HTTP $status")
            if ((status == 200 && start != 0L) || (status == 206 && !c.getHeaderField("Content-Range").orEmpty().startsWith("bytes $start-"))) {
                throw IOException("Film server did not return the requested range")
            }
            left = if (length != C.LENGTH_UNSET.toLong()) length else c.getHeaderField("Content-Length")?.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
            stream = c.inputStream
            address = dataSpec.uri
            transferStarted(dataSpec)
            return left
        } catch (e: Exception) {
            c.disconnect()
            connection = null
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = requireNotNull(stream).read(buffer, offset, if (left < 0) length else minOf(left, length.toLong()).toInt())
        if (n < 0 && left > 0) throw EOFException("Incomplete film range")
        if (n > 0) {
            if (left > 0) left -= n
            bytesTransferred(n)
        }
        return n
    }

    override fun getUri(): Uri? = address
    override fun close() {
        try { stream?.close() } finally {
            stream = null
            connection?.disconnect()
            connection = null
            if (address != null) { address = null; transferEnded() }
        }
    }
}
