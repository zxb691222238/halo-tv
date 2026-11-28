package app.orchard.tv.lite

import android.os.Build
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.ByteArrayOutputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * HTTP for Lite's downloads (icon library, weather). Android 4.1-4.4 support TLS 1.2 but leave it
 * off, and most sites now refuse anything older: [open] enables TLS 1.2 where the provider supports it.
 */
object Net {
    @Volatile private var roots: ByteArray? = null

    fun init(context: android.content.Context) {
        if (Build.VERSION.SDK_INT < 24 && roots == null) roots = context.resources.openRawResource(R.raw.wallpaper_roots).use { it.readBytes() }
    }

    /** Keep system trust and hostname checks; add current public CA roots missing from old firmware. */
    private fun trust(pem: ByteArray?): Array<javax.net.ssl.TrustManager>? {
        if (pem == null) return null
        val system = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        system.init(null as java.security.KeyStore?)
        val original = system.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
        val store = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null, null) }
        val certificates = java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificates(java.io.ByteArrayInputStream(pem))
        certificates.forEachIndexed { index, certificate -> store.setCertificateEntry("wallpaper-$index", certificate) }
        val additional = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        additional.init(store)
        val extra = additional.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
        return arrayOf(object : javax.net.ssl.X509TrustManager {
            override fun getAcceptedIssuers() = original.acceptedIssuers + extra.acceptedIssuers
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, type: String) = original.checkClientTrusted(chain, type)
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, type: String) {
                try { original.checkServerTrusted(chain, type) }
                catch (_: java.security.cert.CertificateException) { extra.checkServerTrusted(chain, type) }
            }
        })
    }

    private fun makeTls(pem: ByteArray?): SSLSocketFactory =
        AllProtocols(SSLContext.getInstance("TLS").apply { init(null, trust(pem), null) }.socketFactory)

    // A request made during process startup must not cache a factory without the later CA roots.
    private val systemTls by lazy { makeTls(null) }
    private val wallpaperTls by lazy { runCatching { makeTls(requireNotNull(roots)) }.getOrElse { systemTls } }
    private val tls: SSLSocketFactory?
        get() = if (Build.VERSION.SDK_INT >= 24) null else if (roots == null) systemTls else wallpaperTls

    fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8_000
        readTimeout = 15_000
        if (this is HttpsURLConnection) tls?.let { sslSocketFactory = it }
    }

    private const val TEXT_LIMIT = 4_000_000L
    private const val IMAGE_LIMIT = 8_000_000L

    /** Reads at most [limit] bytes; also stop a sheet worker after it is interrupted. */
    internal fun copyBounded(input: InputStream, output: OutputStream, limit: Long): Long {
        require(limit >= 0)
        val buffer = ByteArray(16 * 1024)
        var count = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("download interrupted")
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            count += n
            require(count <= limit) { "download exceeds size limit" }
            output.write(buffer, 0, n)
        }
        return count
    }

    fun bytes(url: String, limit: Long): ByteArray {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            val expected = c.contentLength.toLong()
            require(expected <= limit) { "download exceeds size limit" }
            return c.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val count = copyBounded(input, output, limit)
                check(expected < 0 || count == expected) { "incomplete download" }
                output.toByteArray()
            }
        } finally { c.disconnect() }
    }

    fun text(url: String): String = bytes(url, TEXT_LIMIT).toString(Charsets.UTF_8)

    /** Publish only a complete, bounded download; a failure leaves the previous file intact. */
    fun download(url: String, to: File) {
        val parent = requireNotNull(to.parentFile)
        val tmp = File.createTempFile(to.name.padEnd(3, '_'), ".part", parent)
        try {
            val c = open(url)
            try {
                if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
                val expected = c.contentLength.toLong()
                require(expected <= IMAGE_LIMIT) { "download exceeds size limit" }
                val count = c.inputStream.use { input -> java.io.FileOutputStream(tmp).use { copyBounded(input, it, IMAGE_LIMIT) } }
                check(expected < 0 || count == expected) { "incomplete download" }
            } finally { c.disconnect() }
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("download interrupted")
            check(tmp.renameTo(to)) { "could not keep $to" }
        } finally { tmp.delete() }
    }

}

/** Retains enabled TLS versions and enables supported modern versions on older providers. */
class AllProtocols(private val base: SSLSocketFactory) : SSLSocketFactory() {
    private fun on(s: Socket): Socket {
        if (s is SSLSocket) {
            val supported = s.supportedProtocols
            val modern = listOf("TLSv1.2", "TLSv1.3").filter { it in supported }
            s.enabledProtocols = (s.enabledProtocols.filter { it.startsWith("TLS") } + modern).distinct().toTypedArray()
        }
        return s
    }
    override fun getDefaultCipherSuites(): Array<String> = base.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = base.supportedCipherSuites
    override fun createSocket(): Socket = on(base.createSocket())
    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean) = on(base.createSocket(s, host, port, autoClose))
    override fun createSocket(host: String, port: Int) = on(base.createSocket(host, port))
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = on(base.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress, port: Int) = on(base.createSocket(host, port))
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int) = on(base.createSocket(address, port, localAddress, localPort))
}
