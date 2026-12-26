package com.mihomo.tproxy.data

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

data class SubResult(
    val content: String,
    val upload: Long = 0,
    val download: Long = 0,
    val total: Long = 0,
    val expire: Long = 0,
    val title: String = ""
)

object SubFetcher {

    const val DEFAULT_UA = "clash.meta/v1.19.36 (TunClash)"
    const val MAX_RESPONSE_BYTES = 24 * 1024 * 1024

    /** Accepts any server certificate. Only used when the user opts in (self-signed / intranet). */
    private val insecureSocketFactory: SSLSocketFactory by lazy {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }), SecureRandom())
        ctx.socketFactory
    }

    private val insecureHostnameVerifier = HostnameVerifier { _, _ -> true }

    fun fetch(
        url: String,
        timeoutMs: Int = 20000,
        insecure: Boolean = false,
        proxyPort: Int? = null,
        maxBytes: Int = MAX_RESPONSE_BYTES
    ): SubResult {
        val limit = maxBytes.coerceAtLeast(1)
        if (proxyPort != null && proxyPort in 1024..65535) {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
            val viaProxy = runCatching {
                fetchOnce(url, minOf(timeoutMs, 7000), timeoutMs, insecure, proxy, limit)
            }
            if (viaProxy.isSuccess) return viaProxy.getOrThrow()
        }
        return fetchOnce(url, timeoutMs, timeoutMs, insecure, null, limit)
    }

    private fun isHttpUrl(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
        val url = runCatching { URL(trimmed) }.getOrNull() ?: return false
        val scheme = url.protocol?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !url.host.isNullOrBlank()
    }

    private fun fetchOnce(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        insecure: Boolean,
        proxy: Proxy?,
        maxBytes: Int
    ): SubResult {
        var current = url.trim()
        var redirects = 0
        while (redirects < 6) {
            if (!isHttpUrl(current)) error("不支持的订阅地址协议")
            val u = URL(current)
            val c = ((if (proxy != null) u.openConnection(proxy) else u.openConnection()) as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", DEFAULT_UA)
                setRequestProperty("Accept", "*/*")
                if (insecure && this is HttpsURLConnection) {
                    sslSocketFactory = insecureSocketFactory
                    hostnameVerifier = insecureHostnameVerifier
                }
            }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: error("重定向地址缺失")
                    val next = runCatching { URL(u, loc).toString() }.getOrNull()
                        ?: error("重定向地址无效")
                    if (!isHttpUrl(next)) error("不支持的订阅重定向协议")
                    current = next
                    redirects++
                    continue
                }
                if (code !in 200..299) error("HTTP " + code)
                if (c.contentLengthLong > maxBytes.toLong()) error("订阅内容超过大小限制")
                val info = c.getHeaderField("subscription-userinfo") ?: c.getHeaderField("Subscription-Userinfo") ?: ""
                val rawTitle = c.getHeaderField("content-disposition")?.let { cd ->
                    Regex("""filename\*?=(?:UTF-8''|")?([^";]+)""").find(cd)?.groupValues?.get(1)
                } ?: ""
                val title = runCatching { java.net.URLDecoder.decode(rawTitle, "UTF-8") }.getOrDefault(rawTitle)
                val bytes = c.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        if (total > maxBytes) error("订阅内容超过大小限制")
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
                val text = bytes.toString(Charsets.UTF_8)
                var up = 0L; var down = 0L; var total = 0L; var expire = 0L
                info.split(";").forEach { kv ->
                    val k = kv.substringBefore("=").trim().lowercase()
                    val v = kv.substringAfter("=", "0").trim().toLongOrNull() ?: 0L
                    when (k) {
                        "upload" -> up = v
                        "download" -> down = v
                        "total" -> total = v
                        "expire" -> expire = v
                    }
                }
                return SubResult(text, up, down, total, expire, title)
            } finally {
                runCatching { c.disconnect() }
            }
        }
        error("重定向次数过多")
    }
}
